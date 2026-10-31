package com.plint.domain.project.dto;

public record ProjectSummaryResponse(
        Long projectId,
        String name,
        String latestVersion // 예: v2, v2.1 (기획서가 없으면 null)
) {
}
