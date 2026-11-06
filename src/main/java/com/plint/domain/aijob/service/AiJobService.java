package com.plint.domain.aijob.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobStatus;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.aijob.dto.AiJobResponse;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.document.service.DocumentAnalyzeService;
import com.plint.domain.issue.service.IssueOptionService;
import com.plint.domain.teamrule.service.TeamRuleService;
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
            case DOC_ANALYZE -> documentAnalyzeService.start(userId, job.getTargetId(), false);
            case ISSUE_OPTIONS -> issueOptionService.retry(userId, job.getTargetId());
            case RULE_RECHECK -> teamRuleService.retry(userId, job);
            // 다른 작업은 만드는 이슈에서 이어 붙임
            default -> throw new IllegalStateException("다시 시도를 아직 지원하지 않는 작업: " + job.getKind());
        };
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_404_JOB_NOT_FOUND));
    }
}
