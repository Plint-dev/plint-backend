package com.plint.domain.document.dto;

import com.plint.domain.document.entity.DocumentVersionStatus;

public record ProjectCreateResponse(
        Long projectId,
        Long versionId,
        String version,
        DocumentVersionStatus status,
        int extractionChecks, // 확인할 표 · 2단 위치 수 (#20 전까지 0)
        ProjectCreateNext next
) {
}
