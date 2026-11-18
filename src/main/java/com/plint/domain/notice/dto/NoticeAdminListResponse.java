package com.plint.domain.notice.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 운영자용 공지 목록 (NOTICE-07). 숨긴 공지 포함, 최신순
 */
public record NoticeAdminListResponse(List<Item> items, int page, int size, long totalElements, int totalPages,
                                      boolean hasNext) {

    /**
     * @param updatedAt 고친 적 없으면 null
     */
    public record Item(Long noticeId, String kind, String title, boolean hidden, OffsetDateTime createdAt,
                       OffsetDateTime updatedAt) {
    }
}
