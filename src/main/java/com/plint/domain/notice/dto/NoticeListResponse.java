package com.plint.domain.notice.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 관리자 공지 목록 (NOTICE-02). 최신순
 *
 * @param newCount 읽지 않았고 올린 지 7일 이내인 공지 수 (N 표시)
 */
public record NoticeListResponse(int newCount, List<Item> items, int page, int size, long totalElements,
                                 int totalPages, boolean hasNext) {

    /**
     * @param isNew 읽지 않았고 올린 지 7일 이내
     */
    public record Item(Long noticeId, String kind, String title, OffsetDateTime createdAt, boolean read,
                       boolean isNew) {
    }
}
