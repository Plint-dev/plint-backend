package com.plint.domain.feedback.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 피드백 목록 (FDB-01). page는 1부터
 */
public record FeedbackListResponse(List<Item> items, int page, int size, long totalElements, int totalPages) {

    /**
     * @param category   AI 분류 (BUG / INCONVENIENCE / SUGGESTION / POSITIVE, 아직 분류 전이면 null)
     * @param source     FORM / APP_STORE / PLAY_STORE
     * @param topic      AI가 묶은 주제 (분류 전이면 null)
     * @param issueLabel 이 피드백으로 올린 이슈 (없으면 null)
     */
    public record Item(Long feedbackId, String content, String category, String source, String topic,
                       OffsetDateTime writtenAt, String issueLabel) {
    }
}
