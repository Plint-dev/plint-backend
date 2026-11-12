package com.plint.domain.aijob.service;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.aijob.dto.AiJobResponse;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.document.service.DocumentAnalyzeService;
import com.plint.domain.issue.service.IssueOptionService;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.domain.task.service.TaskGenerateService;
import com.plint.domain.task.service.TaskUpdateLauncher;
import com.plint.domain.teamrule.service.TeamRuleService;
import com.plint.domain.version.service.ReverifyLauncher;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * AI 작업 상태 조회 (DOC-08) · 다시 시도 (DOC-09)
 */
@Service
@RequiredArgsConstructor
public class AiJobService {

    private final AiJobRepository aiJobRepository;
    private final TeamPermission teamPermission;
    private final DocumentAnalyzeService documentAnalyzeService;
    private final IssueOptionService issueOptionService;
    private final TeamRuleService teamRuleService;
    private final ProjectRepository projectRepository;
    private final ReverifyLauncher reverifyLauncher;
    private final TaskGenerateService taskGenerateService;
    private final TaskUpdateLauncher taskUpdateLauncher;

    /**
     * 프로젝트 팀 멤버면 누구나 (프론트엔드가 2~3초마다 부름)
     */
    @Transactional(readOnly = true)
    public AiJobResponse get(Long userId, Long jobId) {
        AiJob job = job(jobId);
        teamPermission.requireProjectMember(userId, job.getProjectId());
        return AiJobResponse.from(job);
    }

    /**
     * 실패한 작업을 같은 대상으로 새로 시작. 권한 · 상태 확인은 작업을 처음 시작하는 API 규칙을 그대로 따름
     */
    @Transactional
    public AnalyzeResponse retry(Long userId, Long jobId) {
        AiJob job = job(jobId);
        teamPermission.requireProjectMember(userId, job.getProjectId());
        if (job.getStatus() != AiJobStatus.FAILED) {
            throw new BusinessException(ErrorCode.AI_409_NOT_FAILED);
        }
        return switch (job.getKind()) {
            case DOC_ANALYZE, VERSION_MATCH -> documentAnalyzeService.start(userId, job.getTargetId(), false);
            case REVERIFY -> reverifyRetry(userId, job);
            case ISSUE_OPTIONS -> issueOptionService.retry(userId, job.getTargetId());
            case RULE_RECHECK -> teamRuleService.retry(userId, job);
            case TASK_GENERATE -> taskGenerateService.start(userId, job.getProjectId());
            case TASK_UPDATE -> taskUpdateLauncher.retry(job);
            // 다른 작업은 만드는 이슈에서 이어 붙임
            default -> throw new IllegalStateException("다시 시도를 아직 지원하지 않는 작업: " + job.getKind());
        };
    }

    // 재검사 다시 시도: 관리자 기획자만 (새 버전 확인 완료 · 결정과 같은 사람)
    private AnalyzeResponse reverifyRetry(Long userId, AiJob failed) {
        Long teamId = projectRepository.findById(failed.getProjectId())
                .orElseThrow(() -> new BusinessException(ErrorCode.PROJECT_404_NOT_FOUND)).getTeamId();
        teamPermission.requireAdminWithAnyJob(userId, teamId, Job.PLANNER);
        if (aiJobRepository.existsByKindAndTargetIdAndStatusIn(AiJobKind.REVERIFY, failed.getTargetId(),
                List.of(AiJobStatus.QUEUED, AiJobStatus.RUNNING))) {
            throw new BusinessException(ErrorCode.AI_409_ALREADY_RUNNING);
        }
        AiJob job = reverifyLauncher.queue(failed.getProjectId(), failed.getTargetId());
        return new AnalyzeResponse(job.getId(), job.getKind(), job.getStatus());
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_404_JOB_NOT_FOUND));
    }
}
