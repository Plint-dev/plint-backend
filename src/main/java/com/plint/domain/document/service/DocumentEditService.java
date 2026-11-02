package com.plint.domain.document.service;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.dto.ProjectCreateNext;
import com.plint.domain.document.dto.VersionEditRequest;
import com.plint.domain.document.dto.VersionEditResponse;
import com.plint.domain.document.dto.VersionFileResponse;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.service.DocumentExtractor.Extraction;
import com.plint.domain.project.entity.Project;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.storage.FileStorage;

/**
 * 분석 전 원문 다루기: 추출 확인 · 원문 수정 (DOC-05), 파일 다시 올리기 (DOC-06). 최신 버전 · 관리자 기획자만
 */
@Service
@RequiredArgsConstructor
public class DocumentEditService {

    private final DocumentVersionRepository documentVersionRepository;
    private final ProjectRepository projectRepository;
    private final TeamPermission teamPermission;
    private final DocumentExtractor documentExtractor;
    private final FileStorage fileStorage;
    private final ObjectMapper objectMapper;

    /**
     * 분석이 끝난 원문을 고치면 조각 · 요구사항과 어긋나므로 분석 전(EXTRACTED · CHECKING · FAILED)까지만
     */
    @Transactional
    public VersionEditResponse edit(Long userId, Long versionId, VersionEditRequest request) {
        List<ExtractionChecks.Change> changes = request == null || request.checks() == null ? List.of() : request.checks();
        if (request == null || (request.content() == null && changes.isEmpty())) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "고친 원문이나 확인 항목 처리를 보내 주세요.");
        }
        DocumentVersion version = editable(userId, versionId, "이전 버전은 고칠 수 없습니다.");
        switch (version.getStatus()) {
            case EXTRACTED, CHECKING, FAILED -> {
            }
            case ANALYZING, MATCHING -> throw new BusinessException(ErrorCode.AI_409_ALREADY_RUNNING);
            case READY -> throw new BusinessException(ErrorCode.DOC_409_ALREADY_ANALYZED,
                    "분석을 마친 원문은 고칠 수 없습니다. 새 버전으로 올려 주세요.");
        }

        String content = ExtractionChecks.apply(version.getContent(), request.content(), changes, objectMapper);
        int remaining = ExtractionChecks.pending(content, objectMapper);
        version.editContent(content, remaining);
        return new VersionEditResponse(version.getId(), version.getStatus(), remaining);
    }

    /**
     * 같은 버전의 파일을 바꿔 다시 추출. 분석을 시작하기 전(EXTRACTED · CHECKING)에만
     */
    @Transactional
    public VersionFileResponse replaceFile(Long userId, Long versionId, MultipartFile file, String text) {
        DocumentVersion version = editable(userId, versionId, "이전 버전은 바꿀 수 없습니다.");
        switch (version.getStatus()) {
            case EXTRACTED, CHECKING -> {
            }
            default -> throw new BusinessException(ErrorCode.DOC_409_ALREADY_ANALYZED,
                    "분석을 시작한 버전은 파일을 바꿀 수 없습니다. 새 버전으로 올려 주세요.");
        }

        Extraction extraction = documentExtractor.extract(file, text);
        version.replaceExtraction(extraction.source(), extraction.fileName(), extraction.content(), extraction.checks());
        if (extraction.pdf() != null) {
            String key = DocumentFiles.key(version.getProjectId(), version.getId());
            fileStorage.save(key, extraction.pdf());
            version.attachFile(key);
        }
        return new VersionFileResponse(version.getId(), version.label(), version.getStatus(), extraction.checks(),
                ProjectCreateNext.of(extraction.checks()));
    }

    // 잠근 뒤 권한 · 최신 버전 확인 (분석 시작과 동시에 들어와도 한쪽만 되게)
    private DocumentVersion editable(Long userId, Long versionId, String notLatestMessage) {
        DocumentVersion version = documentVersionRepository.findByIdForUpdate(versionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
        Project project = projectRepository.findById(version.getProjectId())
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
        teamPermission.requireAdminWithAnyJob(userId, project.getTeamId(), Job.PLANNER);
        boolean latest = documentVersionRepository.findFirstByProjectIdOrderByMajorDescMinorDesc(project.getId())
                .map(found -> found.getId().equals(versionId))
                .orElse(false);
        if (!latest) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_LATEST_VERSION, notLatestMessage);
        }
        return version;
    }
}
