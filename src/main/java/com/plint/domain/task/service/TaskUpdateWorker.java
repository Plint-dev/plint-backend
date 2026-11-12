package com.plint.domain.task.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.task.repository.TaskRepository;
import com.plint.domain.task.repository.TaskRepository.Member;
import com.plint.domain.task.repository.TaskUpdateRepository;
import com.plint.domain.task.repository.TaskUpdateRepository.ChangedRequirement;
import com.plint.domain.task.repository.TaskUpdateRepository.NewItem;
import com.plint.domain.task.repository.TaskUpdateRepository.TaskInfo;
import com.plint.domain.task.service.TaskPlacement.Placed;
import com.plint.domain.task.service.TaskUpdateGenerator.Proposal;
import com.plint.domain.task.service.TaskUpdateLauncher.TaskUpdateRequested;
import com.plint.global.util.KstTime;

/**
 * 태스크 갱신안 작업 실행. 빠진 요구사항의 열린 태스크는 코드가 삭제 항목으로, 나머지는 AI가 추가 · 수정 · 삭제를 제안.
 * 추가 항목의 담당자 · 기간은 첫 생성과 같은 규칙(TaskPlacement)으로 미리 채움. 항목이 없으면 묶음을 지움
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskUpdateWorker {

    private static final String FAILED = "태스크 갱신안을 만드는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final String REMOVED_REASON = "요구사항이 기획서에서 빠졌어요.";
    private static final Set<String> OPEN = Set.of("TODO", "IN_PROGRESS");

    private final AiJobRepository aiJobRepository;
    private final TaskRepository taskRepository;
    private final TaskUpdateRepository taskUpdateRepository;
    private final TaskUpdateGenerator taskUpdateGenerator;
    private final NotificationRepository notificationRepository;
    private final TransactionTemplate transactionTemplate;
    private final AiJobLauncher aiJobLauncher;
    private final JdbcClient jdbcClient;

    private record Batch(Long batchId, Long projectId, Long teamId, String triggerType, Long versionId) {
    }

    private record Input(Batch batch, List<ChangedRequirement> changed, List<TaskInfo> tasks, List<Member> members) {
    }

    @TransactionalEventListener
    public void onRequested(TaskUpdateRequested event) {
        aiJobLauncher.launch(event.jobId(), () -> run(event.jobId()));
    }

    public void run(Long jobId) {
        try {
            Input input = transactionTemplate.execute(status -> {
                AiJob job = job(jobId);
                job.start();
                Batch batch = batch(job.getTargetId());
                List<ChangedRequirement> changed = taskUpdateRepository.changedRequirements(batch.projectId(),
                        batch.versionId());
                return new Input(batch, changed, taskUpdateRepository.tasksOf(changed.stream()
                        .map(ChangedRequirement::requirementId).toList()), taskRepository.members(batch.projectId()));
            });
            List<ChangedRequirement> forAi = input.changed().stream()
                    .filter(r -> r.after() != null && !(r.before() == null && "EXCLUDED".equals(r.priority())))
                    .toList();
            List<String> roles = DevRoles.of(input.members().stream().flatMap(m -> m.jobs().stream())
                    .collect(Collectors.toCollection(TreeSet::new)));
            List<Proposal> proposals = forAi.isEmpty() ? List.of()
                    : taskUpdateGenerator.generate(forAi, input.tasks(), roles);

            int saved = transactionTemplate.execute(status -> {
                taskRepository.lockProject(input.batch().projectId());
                List<NewItem> items = items(input, proposals);
                if (items.isEmpty()) {
                    taskUpdateRepository.deleteBatch(input.batch().batchId());
                } else {
                    taskUpdateRepository.insertItems(input.batch().batchId(), items);
                    notifyCreated(input.batch(), items);
                }
                job(jobId).finish(LocalDateTime.now());
                return items.size();
            });
            log.info("태스크 갱신안: jobId={} batchId={} items={}", jobId, input.batch().batchId(), saved);
        } catch (RuntimeException e) {
            log.error("태스크 갱신안 실패: jobId={}", jobId, e);
            transactionTemplate.executeWithoutResult(status -> job(jobId).fail(FAILED, LocalDateTime.now()));
        }
    }

    private List<NewItem> items(Input input, List<Proposal> proposals) {
        List<NewItem> items = new ArrayList<>();
        Set<Long> touched = new HashSet<>();
        for (ChangedRequirement requirement : input.changed()) {
            if (requirement.after() != null) {
                continue;
            }
            for (TaskInfo task : input.tasks()) {
                if (task.requirementId().equals(requirement.requirementId()) && OPEN.contains(task.status())
                        && touched.add(task.taskId())) {
                    items.add(new NewItem("DELETE", requirement.requirementId(), task.taskId(),
                            proposed(task, null, null, REMOVED_REASON)));
                }
            }
        }
        for (Proposal proposal : proposals) {
            if (proposal.task() != null && touched.add(proposal.task().taskId())) {
                items.add(new NewItem(proposal.action(), proposal.requirement().requirementId(),
                        proposal.task().taskId(), proposed(proposal.task(), proposal.title(), proposal.description(),
                        proposal.reason())));
            }
        }
        List<Proposal> adds = proposals.stream().filter(p -> "ADD".equals(p.action())).toList();
        List<Placed> placed = TaskPlacement.place(adds.stream()
                        .map(p -> new TaskGenerator.Generated(p.requirement().requirementId(), p.title(),
                                p.description(), p.role(), p.days()))
                        .toList(), input.members(), taskRepository.busyUntil(input.batch().projectId()),
                LocalDate.now(KstTime.ZONE));
        for (int i = 0; i < adds.size(); i++) {
            Proposal add = adds.get(i);
            Placed place = placed.get(i);
            Map<String, Object> proposed = new LinkedHashMap<>();
            proposed.put("title", add.title());
            proposed.put("description", add.description());
            proposed.put("role", add.role());
            proposed.put("days", add.days());
            proposed.put("assigneeId", place.assigneeId());
            proposed.put("startDate", place.startDate().toString());
            proposed.put("endDate", place.endDate().toString());
            proposed.put("reason", add.reason());
            items.add(new NewItem("ADD", add.requirement().requirementId(), null, proposed));
        }
        return items;
    }

    // MODIFY · DELETE 항목: 바꿀 값과 바꾸기 전 값
    private static Map<String, Object> proposed(TaskInfo task, String title, String description, String reason) {
        Map<String, Object> proposed = new LinkedHashMap<>();
        if (title != null) {
            proposed.put("title", title);
            proposed.put("description", description);
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("title", task.title());
        before.put("description", task.description());
        before.put("status", task.status());
        proposed.put("before", before);
        proposed.put("reason", reason);
        return proposed;
    }

    // 개발 직무 멤버에게 갱신안이 생겼다고 알림
    private void notifyCreated(Batch batch, List<NewItem> items) {
        Map<String, Object> counts = new LinkedHashMap<>();
        for (String type : List.of("ADD", "MODIFY", "DELETE")) {
            counts.put(type.toLowerCase(), items.stream().filter(item -> type.equals(item.changeType())).count());
        }
        Map<String, Object> payload = Map.of("batchId", batch.batchId(), "projectId", batch.projectId(),
                "trigger", batch.triggerType(), "counts", counts);
        for (Long userId : taskUpdateRepository.developers(batch.projectId())) {
            notificationRepository.save(userId, batch.teamId(), "TASK_UPDATE_CREATED", payload);
        }
    }

    private Batch batch(Long batchId) {
        return jdbcClient.sql("""
                        SELECT b.task_update_batch_id, b.project_id, p.team_id, b.trigger_type, b.trigger_version_id
                        FROM task_update_batches b JOIN projects p ON p.project_id = b.project_id
                        WHERE b.task_update_batch_id = :id
                        """)
                .param("id", batchId)
                .query((rs, rowNum) -> new Batch(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4),
                        rs.getLong(5)))
                .single();
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }
}
