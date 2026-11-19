package com.plint.domain.document.service;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.project.entity.Project;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.domain.version.service.VersionMatchWorker.VersionMatchRequested;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * AI 분석 시작 (DOC-07). 작업만 만들고 바로 응답, 실제 분석은 커밋 뒤 DocumentAnalyzeWorker가 비동기로
 */
@Service
@RequiredArgsConstructor
public class DocumentAnalyzeService {

    private final DocumentVersionRepository documentVersionRepository;
    private final ProjectRepository projectRepository;
    private final AiJobRepository aiJobRepository;
    private final TeamPermission teamPermission;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    @Transactional
    public AnalyzeResponse start(Long userId, Long versionId, boolean force) {
        DocumentVersion version = documentVersionRepository.findByIdForUpdate(versionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
        Project project = projectRepository.findById(version.getProjectId())
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
        teamPermission.requireAdminWithAnyJob(userId, project.getTeamId(), Job.PLANNER);

        boolean latest = documentVersionRepository.findFirstByProjectIdOrderByMajorDescMinorDesc(project.getId())
                .map(found -> found.getId().equals(versionId))
                .orElse(false);
        if (!latest) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_LATEST_VERSION);
        }
        // 표는 확인 · 수정 · 분석에서 빼기 중 하나를 해야 함 (2단 등 다른 항목만 force로 넘김).
        // 실패 뒤 다시 시작할 때도 (이 규칙 전에 force로 넘긴 버전)
        boolean retryable = switch (version.getStatus()) {
            case CHECKING, FAILED -> true;
            default -> false;
        };
        if (retryable && ExtractionChecks.pendingTables(version.getContent(), objectMapper) > 0) {
            throw new BusinessException(ErrorCode.DOC_409_TABLE_CHECK_PENDING);
        }
        switch (version.getStatus()) {
            case EXTRACTED, FAILED -> {
            }
            case CHECKING -> {
                if (!force) {
                    throw new BusinessException(ErrorCode.DOC_409_EXTRACTION_REMAINING);
                }
            }
            case ANALYZING, MATCHING -> throw new BusinessException(ErrorCode.AI_409_ALREADY_RUNNING);
            case READY -> throw new BusinessException(ErrorCode.DOC_409_ALREADY_ANALYZED);
        }
        for (AiJobKind kind : List.of(AiJobKind.DOC_ANALYZE, AiJobKind.VERSION_MATCH)) {
            if (aiJobRepository.existsByKindAndTargetIdAndStatusIn(kind, versionId,
                    List.of(AiJobStatus.QUEUED, AiJobStatus.RUNNING))) {
                throw new BusinessException(ErrorCode.AI_409_ALREADY_RUNNING);
            }
        }

        // 새 파일로 올린 큰 버전(v2 이상)은 앞 버전과 요구사항을 짝지음 (DOC-02 · #34)
        boolean newMajor = version.getMajor() > 1;
        AiJob job = aiJobRepository.save(AiJob.queue(project.getId(),
                newMajor ? AiJobKind.VERSION_MATCH : AiJobKind.DOC_ANALYZE, versionId));
        version.startAnalyzing();
        eventPublisher.publishEvent(newMajor ? new VersionMatchRequested(job.getId())
                : new DocumentAnalyzeRequested(job.getId()));
        return new AnalyzeResponse(job.getId(), job.getKind(), job.getStatus());
    }

    /**
     * 작업 커밋 뒤 비동기 분석을 시작하라는 신호
     */
    public record DocumentAnalyzeRequested(Long jobId) {
    }
}
