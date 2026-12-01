package com.plint.domain.version.dto;

import com.plint.domain.document.dto.ProjectCreateNext;
import com.plint.domain.document.entity.DocumentVersionStatus;

/**
 * 새 버전 올리기 결과 (DOC-02)
 *
 * @param version          큰 버전 +1 (예: v3). 기획서가 없던 프로젝트면 v1
 * @param extractionChecks 확인할 표 · 2단 위치 수
 * @param next             EXTRACTION_CHECK(추출 확인) / ANALYZE(바로 AI 분석)
 */
public record VersionUploadResponse(Long versionId, String version, DocumentVersionStatus status,
                                    int extractionChecks, ProjectCreateNext next) {
}
