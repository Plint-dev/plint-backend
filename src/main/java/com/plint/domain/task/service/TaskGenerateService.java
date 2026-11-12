package com.plint.domain.task.service;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.task.repository.TaskRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * AI 첫 태스크 생성 (TSK-01). 프로젝트당 한 번, 개발 직무만. 실패하면 AI 작업 다시 시도(DOC-09)로 다시 시작
 */
@Service
@RequiredArgsConstructor
public class TaskGenerateService {

    private final TaskRepository taskRepository;
    private final TeamPermission teamPermission;
    private final AiJobRepository aiJobRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final JdbcClient jdbcClient;

    public record TaskGenerateRequested(Long jobId) {
    }

    @Transactional
    public AnalyzeResponse start(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        teamPermission.requireAnyJob(userId, membership.teamId(), Job.FRONTEND, Job.BACKEND);
        taskRepository.lockProject(projectId);
        if (taskRepository.generated(projectId)) {
            throw new BusinessException(ErrorCode.TASK_409_ALREADY_GENERATED);
        }
        if (aiJobRepository.existsByProjectIdAndKindAndStatusIn(projectId, AiJobKind.TASK_GENERATE,
                List.of(AiJobStatus.QUEUED, AiJobStatus.RUNNING))) {
            throw new BusinessException(ErrorCode.AI_409_ALREADY_RUNNING, "첫 태스크를 이미 만들고 있습니다.");
        }
        if (!hasRequirements(projectId)) {
            throw new BusinessException(ErrorCode.TASK_409_NO_DOCUMENT);
        }
        AiJob job = aiJobRepository.save(AiJob.queue(projectId, AiJobKind.TASK_GENERATE, projectId));
        eventPublisher.publishEvent(new TaskGenerateRequested(job.getId()));
        return new AnalyzeResponse(job.getId(), job.getKind(), job.getStatus());
    }

    // 분석이 끝난 버전이 있고, 태스크를 만들 요구사항(지워지지 않고 제외가 아닌)이 하나 이상
    private boolean hasRequirements(Long projectId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM document_versions WHERE project_id = :projectId AND status = 'READY')
                           AND EXISTS (SELECT 1 FROM requirements WHERE project_id = :projectId
                                       AND deleted_in_version_id IS NULL
                                       AND (priority IS NULL OR priority <> 'EXCLUDED'))
                        """)
                .param("projectId", projectId)
                .query(Boolean.class)
                .single();
    }
}
