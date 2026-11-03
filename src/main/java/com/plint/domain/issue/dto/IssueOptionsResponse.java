package com.plint.domain.issue.dto;

import java.util.List;

/**
 * AI 참고 선택지 (ISS-05). GENERATING · FAILED면 perspectives · items는 빈 목록
 *
 * @param status READY / GENERATING / FAILED
 * @param jobId  GENERATING · FAILED일 때 AI 작업 ID (상태 조회 · 다시 시도용), READY면 null
 */
public record IssueOptionsResponse(
        String status,
        Long jobId,
        List<Perspective> perspectives,
        List<Item> items
) {

    public static IssueOptionsResponse ready(List<Perspective> perspectives, List<Item> items) {
        return new IssueOptionsResponse("READY", null, perspectives, items);
    }

    public static IssueOptionsResponse pending(String status, Long jobId) {
        return new IssueOptionsResponse(status, jobId, List.of(), List.of());
    }

    /**
     * @param view     UX / DEV / SECURITY / PLANNING
     * @param position 그 관점의 입장
     * @param risk     가장 걱정하는 위험
     */
    public record Perspective(String view, String position, String risk) {
    }

    /**
     * @param order A, B, C
     * @param pros  좋아지는 점
     * @param cons  감수할 점
     */
    public record Item(Long optionId, String order, String title, List<String> pros, List<String> cons) {
    }
}
