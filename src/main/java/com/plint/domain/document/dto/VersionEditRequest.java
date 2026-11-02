package com.plint.domain.document.dto;

import java.util.List;

import tools.jackson.databind.JsonNode;

import com.plint.domain.document.service.ExtractionChecks;

/**
 * @param content 고친 편집기 JSON (없으면 원문은 그대로)
 * @param checks  추출 확인 항목 처리
 */
public record VersionEditRequest(
        JsonNode content,
        List<ExtractionChecks.Change> checks
) {
}
