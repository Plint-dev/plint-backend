package com.plint.domain.task.service;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.task.repository.TaskRepository;
import com.plint.domain.task.repository.TaskUpdateRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 요구사항 문장이 바뀐 버전(결정 반영 · 새 버전 확인 완료)으로 태스크 갱신안 묶음을 만들고 TASK_UPDATE 작업을 시작.
 * AI 첫 태스크를 만들기 전이거나 바뀐 요구사항이 없으면 만들지 않음. 호출하는 쪽 트랜잭션 안에서 부를 것
 */
@Component
@RequiredArgsConstructor
public class TaskUpdateLauncher {

    private final TaskRepository taskRepository;
    private final TaskUpdateRepository taskUpdateRepository;
    private final AiJobRepository aiJobRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final JdbcClient jdbcClient;

    public record TaskUpdateRequested(Long jobId) {
    }

    /**
     * @param triggerType DECISION / NEW_VERSION / REQ_ADDED
     * @return 만든 갱신안 묶음 (안 만들었으면 null)
     */
    public Long queue(Long projectId, Long versionId, String triggerType) {
        if (!taskRepository.generated(projectId)
                || taskUpdateRepository.changedRequirements(projectId, versionId).isEmpty()) {
            return null;
        }
        Long batchId = taskUpdateRepository.createBatch(projectId, triggerType, versionId);
        start(projectId, batchId);
        return batchId;
    }

    /**
     * 실패한 갱신안 작업을 같은 묶음으로 다시 시작 (AI 작업 다시 시도)
     */
    public AnalyzeResponse retry(AiJob failed) {
        Long batchId = failed.getTargetId();
        boolean pending = !jdbcClient.sql("""
                        SELECT 1 FROM task_update_batches b WHERE b.task_update_batch_id = :id AND b.status = 'PENDING'
                          AND NOT EXISTS (SELECT 1 FROM task_update_items i WHERE i.task_update_batch_id = b.task_update_batch_id)
                        FOR UPDATE
                        """)
                .param("id", batchId)
                .query(Integer.class).list().isEmpty();
        if (!pending) {
            throw new BusinessException(ErrorCode.AI_409_NOT_FAILED, "이미 만든 갱신안입니다.");
        }
        if (aiJobRepository.existsByKindAndTargetIdAndStatusIn(AiJobKind.TASK_UPDATE, batchId,
                List.of(AiJobStatus.QUEUED, AiJobStatus.RUNNING, AiJobStatus.DONE))) {
            throw new BusinessException(ErrorCode.AI_409_ALREADY_RUNNING, "갱신안을 이미 만들고 있습니다.");
        }
        AiJob job = start(failed.getProjectId(), batchId);
        return new AnalyzeResponse(job.getId(), job.getKind(), job.getStatus());
    }

    private AiJob start(Long projectId, Long batchId) {
        AiJob job = aiJobRepository.save(AiJob.queue(projectId, AiJobKind.TASK_UPDATE, batchId));
        eventPublisher.publishEvent(new TaskUpdateRequested(job.getId()));
        return job;
    }
}
