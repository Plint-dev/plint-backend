package com.plint.domain.document.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.plint.domain.document.dto.ProjectCreateNext;
import com.plint.domain.document.dto.ProjectCreateResponse;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.service.DocumentExtractor.Extraction;
import com.plint.domain.project.dto.ProjectSummaryResponse;
import com.plint.domain.project.entity.Project;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.storage.FileStorage;

/**
 * 프로젝트를 만들면서 첫 기획서(v1)를 올림 (DOC-01). 기획서 없이 이름만으로도 만들 수 있음. 관리자 기획자만
 */
@Service
@RequiredArgsConstructor
public class ProjectCreateService {

    private static final int MAX_NAME_LENGTH = 100;

    private final ProjectRepository projectRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final TeamPermission teamPermission;
    private final DocumentExtractor documentExtractor;
    private final FileStorage fileStorage;

    /**
     * PDF 또는 붙여넣은 글 중 하나. 글자 추출 · 표 · 2단 찾기까지 끝낸 뒤 응답.
     * 파일 저장에 실패하면 프로젝트 · 버전도 만들지 않음 (트랜잭션 되돌림)
     */
    @Transactional
    public ProjectCreateResponse create(Long userId, Long teamId, String name, MultipartFile file, String text) {
        String projectName = requireNewName(userId, teamId, name);
        // 거를 PDF는 프로젝트를 만들기 전에 거름
        Extraction extraction = documentExtractor.extract(file, text);

        Project project = projectRepository.save(new Project(teamId, projectName));
        DocumentVersion version = documentVersionRepository.save(DocumentVersion.first(project.getId(),
                extraction.source(), extraction.fileName(), extraction.content(), extraction.checks(), userId));
        if (extraction.pdf() != null) {
            String key = DocumentFiles.key(project.getId(), version.getId());
            fileStorage.save(key, extraction.pdf());
            version.attachFile(key);
        }
        return new ProjectCreateResponse(project.getId(), version.getId(), version.label(), version.getStatus(),
                extraction.checks(), ProjectCreateNext.of(extraction.checks()));
    }

    /**
     * 기획서 없이 이름만으로 만듦. 첫 기획서(v1)는 나중에 새 버전 올리기(DOC-02)로
     */
    @Transactional
    public ProjectSummaryResponse createEmpty(Long userId, Long teamId, String name) {
        String projectName = requireNewName(userId, teamId, name);
        Project project = projectRepository.save(new Project(teamId, projectName));
        return new ProjectSummaryResponse(project.getId(), projectName, null, false);
    }

    // 권한 · 이름 확인. 이름이 같으면 어느 프로젝트인지 구분하기 어려워 막음 (TC-18)
    private String requireNewName(Long userId, Long teamId, String name) {
        teamPermission.requireAdminWithAnyJob(userId, teamId, Job.PLANNER);
        String projectName = validateName(name);
        if (projectRepository.existsNameInTeam(teamId, projectName)) {
            throw new BusinessException(ErrorCode.PROJECT_409_NAME_DUPLICATED);
        }
        return projectName;
    }

    private static String validateName(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "프로젝트 이름은 1~100자로 써 주세요.");
        }
        return trimmed;
    }
}
