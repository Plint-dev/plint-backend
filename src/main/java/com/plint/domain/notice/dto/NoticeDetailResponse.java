package com.plint.domain.notice.dto;

import java.time.OffsetDateTime;

public record NoticeDetailResponse(Long noticeId, String kind, String title, String content,
                                   OffsetDateTime createdAt) {
}
