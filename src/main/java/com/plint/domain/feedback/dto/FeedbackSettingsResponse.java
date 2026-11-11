package com.plint.domain.feedback.dto;

import java.time.OffsetDateTime;

/**
 * 피드백 수집 설정 (FDB-03)
 *
 * @param formUrl         공개 폼 링크
 * @param autoCollect     스토어 리뷰 자동 수집 (매일 03:00, 지금은 앱스토어만)
 * @param playStoreId     저장만 함 (구글 플레이 수집은 후기능)
 * @param lastCollectedAt 마지막 수집 시각 (없으면 null)
 */
public record FeedbackSettingsResponse(String formUrl, boolean formReceiving, boolean autoCollect, String appStoreId,
                                       String playStoreId, OffsetDateTime lastCollectedAt) {
}
