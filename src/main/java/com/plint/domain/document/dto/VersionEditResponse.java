package com.plint.domain.document.dto;

import com.plint.domain.document.entity.DocumentVersionStatus;

public record VersionEditResponse(
        Long versionId,
        DocumentVersionStatus status, // 남은 항목이 있으면 CHECKING, 없으면 EXTRACTED
        int remainingChecks
) {
}
