package com.plint.domain.notification.dto;

import java.util.List;

/**
 * 팀 알림 설정 저장 (TEAM-18). 조회와 같은 모양. items는 바꿀 종류만 보내도 됨 (안 보낸 종류는 그대로)
 *
 * @param digestTimes 요약 메일 시간 1~3개, 중복 없음 (HH:mm). 보내지 않으면 그대로
 * @param dnd         보내지 않으면 그대로
 */
public record NotificationSettingsRequest(List<Item> items, List<String> digestTimes, Dnd dnd) {

    public record Item(String type, String mode) {
    }

    public record Dnd(Boolean enabled, String start, String end) {
    }
}
