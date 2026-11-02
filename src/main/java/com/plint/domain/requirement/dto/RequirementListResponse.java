package com.plint.domain.requirement.dto;

import java.util.List;

/**
 * 요구사항 표 (REQ-01). page는 1부터
 *
 * @param emptyReason 결과가 0개일 때 SEARCH(검색어) / FILTER(필터), 아니면 null
 */
public record RequirementListResponse(
        List<Item> items,
        int page,
        int size,
        long totalElements,
        int totalPages,
        String emptyReason
) {

    /**
     * @param priorityConfirmed false면 AI 추천 (회색 표시)
     * @param issueCount        미결 이슈 수
     * @param deleted           최신 버전에서 빠진 요구사항
     */
    public record Item(Long requirementId, String label, String text, List<String> fields, String priority,
                       boolean priorityConfirmed, int issueCount, boolean deleted) {
    }
}
