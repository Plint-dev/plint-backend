package com.plint.domain.notice.dto;

import java.time.OffsetDateTime;

/**
 * @param updatedAt 마지막으로 고친 시각, 고친 적 없으면 null
 */
public record NoticeDetailResponse(Long noticeId, String kind, String title, String content,
                                   OffsetDateTime createdAt, OffsetDateTime updatedAt) {
}
