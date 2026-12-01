package com.plint.domain.version.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.plint.domain.document.dto.ProjectCreateNext;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.entity.DocumentVersionStatus;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.service.DocumentExtractor;
import com.plint.domain.document.service.DocumentExtractor.Extraction;
import com.plint.domain.document.service.DocumentFiles;
import com.plint.domain.project.entity.Project;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.domain.version.dto.VersionUploadResponse;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.storage.FileStorage;

/**
 * 서비스 밖에서 고친 기획서를 새 파일로 올려 큰 버전을 만듦 (DOC-02, 정책서 06a). 관리자 기획자만.
 * 이후 흐름은 첫 업로드와 같음: 추출 확인(DOC-05 · 06) → 분석 시작(DOC-07)에서 앞 버전과 짝짓기.
 * 기획서 없이 만든 프로젝트면 첫 기획서(v1)가 되고, 짝짓기 없이 처음 분석을 함
 */
@Service
@RequiredArgsConstructor
public class VersionUploadService {

    private final ProjectRepository projectRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final TeamPermission teamPermission;
    private final DocumentExtractor documentExtractor;
    private final FileStorage fileStorage;

    @Transactional
    public VersionUploadResponse upload(Long userId, Long projectId, MultipartFile file, String text) {
        Project project = projectRepository.findByIdForUpdate(projectId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROJECT_404_NOT_FOUND));
        teamPermission.requireAdminWithAnyJob(userId, project.getTeamId(), Job.PLANNER);
        DocumentVersion latest = documentVersionRepository.findFirstByProjectIdOrderByMajorDescMinorDesc(projectId)
                .orElse(null);
        if (latest == null) {
            Extraction extraction = documentExtractor.extract(file, text);
            return save(DocumentVersion.first(projectId, extraction.source(), extraction.fileName(),
                    extraction.content(), extraction.checks(), userId), extraction);
        }
        // 최신 버전이 분석 · 새 버전 확인까지 끝나야 다음 큰 버전을 올림
        if (latest.getStatus() == DocumentVersionStatus.MATCHING) {
            throw new BusinessException(ErrorCode.DOC_409_VERSION_CHECK_REMAINING);
        }
        // 새 버전을 올리고 분석 전(추출 확인 중)에 두고 나간 버전이 있으면, 막지 않고 그 버전을 이 파일로 바꿔 이어 씀 (같은 번호)
        if (latest.isDraft() && documentVersionRepository.countByProjectId(projectId) > 1) {
            return replaceDraft(latest, file, text);
        }
        if (latest.getStatus() != DocumentVersionStatus.READY) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_ANALYZED,
                    "최신 버전의 추출 확인 · 분석을 먼저 끝내 주세요.");
        }
        Extraction extraction = documentExtractor.extract(file, text);
        return save(DocumentVersion.nextMajor(latest, extraction.source(), extraction.fileName(),
                extraction.content(), extraction.checks(), userId), extraction);
    }

    private VersionUploadResponse save(DocumentVersion created, Extraction extraction) {
        DocumentVersion version = documentVersionRepository.save(created);
        if (extraction.pdf() != null) {
            String key = DocumentFiles.key(version.getProjectId(), version.getId());
            fileStorage.save(key, extraction.pdf());
            version.attachFile(key);
        }
        return new VersionUploadResponse(version.getId(), version.label(), version.getStatus(),
                extraction.checks(), ProjectCreateNext.of(extraction.checks()));
    }

    private VersionUploadResponse replaceDraft(DocumentVersion draft, MultipartFile file, String text) {
        Extraction extraction = documentExtractor.extract(file, text);
        draft.replaceExtraction(extraction.source(), extraction.fileName(), extraction.content(), extraction.checks());
        if (extraction.pdf() != null) {
            String key = DocumentFiles.key(draft.getProjectId(), draft.getId());
            fileStorage.save(key, extraction.pdf());
            draft.attachFile(key);
        }
        return new VersionUploadResponse(draft.getId(), draft.label(), draft.getStatus(),
                extraction.checks(), ProjectCreateNext.of(extraction.checks()));
    }
}
