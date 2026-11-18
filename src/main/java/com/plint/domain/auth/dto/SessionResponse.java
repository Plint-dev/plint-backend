package com.plint.domain.auth.dto;

import java.time.OffsetDateTime;

/**
 * 로그인한 기기 (AUTH-17)
 *
 * @param device  브라우저 · OS 요약 (예: "Chrome · macOS")
 * @param current 지금 이 화면을 연 기기
 */
public record SessionResponse(String sessionId, String device, String ip, OffsetDateTime createdAt,
                              OffsetDateTime lastUsedAt, boolean current) {
}
