package com.plint.domain.servicefeedback.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 운영자용 Plint 피드백 목록. 최신순
 */
public record ServiceFeedbackAdminListResponse(List<Item> items, int page, int size, long totalElements,
                                               int totalPages, boolean hasNext) {

    /**
     * @param userName  보낸 사람 이름
     * @param userEmail 보낸 사람 이메일 (답할 때 씀)
     */
    public record Item(Long serviceFeedbackId, String kind, String content, String userName, String userEmail,
                       OffsetDateTime createdAt) {
    }
}
