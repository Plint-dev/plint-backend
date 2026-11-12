package com.plint.domain.issue.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 이슈 목록 (ISS-01). page는 1부터
 *
 * @param tabs 탭별 개수 (PENDING · REQUESTING · MINE · REQUESTED_TO_ME · ALL)
 */
public record IssueListResponse(
        Map<String, Integer> tabs,
        List<Item> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {

    /**
     * @param dDay 기한까지 남은 일수 (지나면 음수, 기한 없으면 null)
     */
    public record Item(Long issueId, String label, String title, String issueType, String detectType, String severity,
                       String status, IssuePerson assignee, Requester requester, LocalDate deadline, Integer dDay) {
    }

    /**
     * @param kind AI / FEEDBACK / MEMBER (MEMBER면 name)
     */
    public record Requester(String kind, String name) {
    }
}
