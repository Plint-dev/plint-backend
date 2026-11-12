package com.plint.domain.task.service;

import java.sql.Array;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.ai.service.AiJobLauncher;
import com.plint.domain.task.repository.TaskRepository;
import com.plint.domain.task.repository.TaskRepository.Member;
import com.plint.domain.task.repository.TaskRepository.NewTask;
import com.plint.domain.task.service.TaskGenerateService.TaskGenerateRequested;
import com.plint.domain.task.service.TaskPlacement.Placed;
import com.plint.global.util.KstTime;

/**
 * AI 첫 태스크 생성 작업 실행 (③ 결정 · 요청 뒤). AI 호출 동안은 트랜잭션을 잡지 않음.
 * AI는 내용 · 직무 · 예상 일수만, 담당자 · 날짜는 TaskPlacement 규칙으로 정하고 기간은 미확정으로 저장
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskGenerateWorker {

    private static final String FAILED = "첫 태스크를 만드는 중 문제가 생겼습니다. 다시 시도해 주세요.";

    private final AiJobRepository aiJobRepository;
    private final TaskRepository taskRepository;
    private final TaskGenerator taskGenerator;
    private final TransactionTemplate transactionTemplate;
    private final AiJobLauncher aiJobLauncher;
    private final JdbcClient jdbcClient;

    private record Input(Long projectId, List<TaskGeneratePrompt.Requirement> requirements, Map<String, Long> ids,
                         List<Member> members) {
    }

    @TransactionalEventListener
    public void onRequested(TaskGenerateRequested event) {
        aiJobLauncher.launch(event.jobId(), () -> run(event.jobId()));
    }

    public void run(Long jobId) {
        try {
            Input input = transactionTemplate.execute(status -> {
                AiJob job = job(jobId);
                job.start();
                return input(job.getProjectId());
            });
            List<String> roles = List.copyOf(input.members().stream()
                    .flatMap(member -> member.jobs().stream())
                    .collect(Collectors.toCollection(TreeSet::new)));
            List<TaskGenerator.Generated> generated = taskGenerator.generate(input.requirements(), input.ids(), roles);
            int saved = transactionTemplate.execute(status -> {
                taskRepository.lockProject(input.projectId());
                int count = 0;
                // 다른 작업이 먼저 만들었으면 겹치지 않게 건너뜀
                if (!aiTasksExist(input.projectId())) {
                    List<Placed> placed = TaskPlacement.place(generated, input.members(),
                            taskRepository.busyUntil(input.projectId()), LocalDate.now(KstTime.ZONE));
                    for (Placed task : placed) {
                        taskRepository.insert(new NewTask(input.projectId(), null, task.task().requirementId(),
                                task.task().title(), task.task().description(), task.task().role(), task.assigneeId(),
                                task.startDate(), task.endDate(), false, "AI"));
                        count++;
                    }
                }
                job(jobId).finish(LocalDateTime.now());
                return count;
            });
            log.info("AI 첫 태스크: jobId={} tasks={}", jobId, saved);
        } catch (RuntimeException e) {
            log.error("AI 첫 태스크 실패: jobId={}", jobId, e);
            transactionTemplate.executeWithoutResult(status -> job(jobId).fail(FAILED, LocalDateTime.now()));
        }
    }

    // 지워지지 않고 제외(EXCLUDED)가 아닌 요구사항 (우선순위 미확정도 포함), 분석이 끝난 최신 문장
    private Input input(Long projectId) {
        Map<String, Long> ids = new LinkedHashMap<>();
        List<TaskGeneratePrompt.Requirement> requirements = jdbcClient.sql("""
                        SELECT r.requirement_id, r.req_no, r.fields, r.priority, latest.text FROM requirements r
                        JOIN LATERAL (
                            SELECT rr.text FROM requirement_revisions rr
                            JOIN document_versions v ON v.document_version_id = rr.document_version_id
                            WHERE rr.requirement_id = r.requirement_id AND v.status = 'READY'
                            ORDER BY v.major DESC, v.minor DESC LIMIT 1
                        ) latest ON true
                        WHERE r.project_id = :projectId AND r.deleted_in_version_id IS NULL
                          AND (r.priority IS NULL OR r.priority <> 'EXCLUDED')
                        ORDER BY r.req_no
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> {
                    String label = "R-%02d".formatted(rs.getInt("req_no"));
                    ids.put(label, rs.getLong("requirement_id"));
                    return new TaskGeneratePrompt.Requirement(label, strings(rs.getArray("fields")),
                            rs.getString("priority"), rs.getString("text"));
                })
                .list();
        List<Member> members = taskRepository.members(projectId);
        return new Input(projectId, requirements, ids, members);
    }

    private boolean aiTasksExist(Long projectId) {
        return !jdbcClient.sql("SELECT 1 FROM tasks WHERE project_id = :projectId AND created_via = 'AI' LIMIT 1")
                .param("projectId", projectId)
                .query(Integer.class).list().isEmpty();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }
}
