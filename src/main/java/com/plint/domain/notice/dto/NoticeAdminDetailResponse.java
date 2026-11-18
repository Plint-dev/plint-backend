package com.plint.domain.notice.dto;

import java.time.OffsetDateTime;

/**
 * 운영자용 공지 상세 (NOTICE-08) · 수정 결과 (NOTICE-04). 숨긴 공지도 포함
 *
 * @param updatedAt 마지막으로 고친 시각, 고친 적 없으면 null
 */
public record NoticeAdminDetailResponse(Long noticeId, String kind, String title, String content, boolean hidden,
                                        OffsetDateTime createdAt, OffsetDateTime updatedAt) {
}
