package com.plint.domain.document.dto;

import java.time.OffsetDateTime;

import com.plint.domain.document.entity.DocumentSource;

public record VersionSummaryResponse(
        Long versionId,
        String version,
        DocumentSource source,
        OffsetDateTime createdAt,
        boolean latest,
        boolean selectable // 새 버전 확인이 남은 버전은 false
) {
}
