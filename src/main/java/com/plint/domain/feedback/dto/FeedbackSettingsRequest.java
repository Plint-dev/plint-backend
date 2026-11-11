package com.plint.domain.feedback.dto;

/**
 * 피드백 설정 변경 (FDB-04). 보낸 칸만 바뀜. 스토어 ID를 지우려면 빈 문자열
 *
 * @param appStoreId  앱스토어 앱 ID (숫자, 앱 검색 결과의 appStoreId)
 * @param playStoreId 플레이스토어 패키지 이름 (저장만, 수집은 후기능)
 */
public record FeedbackSettingsRequest(Boolean formReceiving, Boolean autoCollect, String appStoreId,
                                      String playStoreId) {
}
