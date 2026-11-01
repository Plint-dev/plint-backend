package com.plint.domain.document.service;

import java.io.IOException;
import java.io.UncheckedIOException;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.dto.ProjectCreateNext;
import com.plint.domain.document.dto.ProjectCreateResponse;
import com.plint.domain.document.entity.DocumentSource;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.project.entity.Project;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.pdf.PdfTextExtractor;
import com.plint.infra.storage.FileStorage;

/**
 * 프로젝트를 만들면서 첫 기획서(v1)를 올림 (DOC-01). 관리자 기획자만
 */
@Service
@RequiredArgsConstructor
public class ProjectCreateService {

    private static final int MAX_NAME_LENGTH = 100;

    private final ProjectRepository projectRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final TeamPermission teamPermission;
    private final PdfTextExtractor pdfTextExtractor;
    private final FileStorage fileStorage;
    private final ObjectMapper objectMapper;

    /**
     * PDF 또는 붙여넣은 글 중 하나. 글자 추출까지 끝낸 뒤 응답.
     * 파일 저장에 실패하면 프로젝트 · 버전도 만들지 않음 (트랜잭션 되돌림)
     */
    @Transactional
    public ProjectCreateResponse create(Long userId, Long teamId, String name, MultipartFile file, String text) {
        teamPermission.requireAdminWithAnyJob(userId, teamId, Job.PLANNER);
        String projectName = validateName(name);
        boolean hasFile = file != null && !file.isEmpty();
        boolean hasText = text != null && !text.isBlank();
        if (hasFile == hasText) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "PDF 파일과 붙여넣은 글 중 하나만 보내 주세요.");
        }

        // 거를 PDF는 프로젝트를 만들기 전에 거름
        byte[] pdf = hasFile ? bytes(file) : null;
        String content = hasFile
                ? EditorContent.fromPages(pdfTextExtractor.extractPages(pdf), objectMapper)
                : EditorContent.fromText(text, objectMapper);

        Project project = projectRepository.save(new Project(teamId, projectName));
        DocumentVersion version = documentVersionRepository.save(DocumentVersion.first(project.getId(),
                hasFile ? DocumentSource.UPLOAD : DocumentSource.PASTE,
                hasFile ? fileName(file) : null, content, userId));
        if (hasFile) {
            String key = "projects/%d/versions/%d.pdf".formatted(project.getId(), version.getId());
            fileStorage.save(key, pdf);
            version.attachFile(key);
        }
        return new ProjectCreateResponse(project.getId(), version.getId(), version.label(), version.getStatus(),
                0, ProjectCreateNext.ANALYZE);
    }

    private static String validateName(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "프로젝트 이름은 1~100자로 써 주세요.");
        }
        return trimmed;
    }

    // 원래 파일 이름 (DB 칸 255자)
    private static String fileName(MultipartFile file) {
        String original = file.getOriginalFilename();
        if (original == null || original.isBlank()) {
            return "document.pdf";
        }
        String base = original.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        return base.length() > 255 ? base.substring(base.length() - 255) : base;
    }

    private static byte[] bytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
