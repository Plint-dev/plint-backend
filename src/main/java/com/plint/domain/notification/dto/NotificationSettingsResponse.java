package com.plint.domain.notification.dto;

import java.util.List;

/**
 * 팀 알림 설정 (TEAM-17)
 *
 * @param digestTimes 요약 메일 시간 1~3개 (HH:mm)
 * @param dnd         방해 금지 시간 (켜면 그동안 모든 메일을 막고 끝날 때 한꺼번에)
 */
public record NotificationSettingsResponse(List<Item> items, List<String> digestTimes, Dnd dnd) {

    /**
     * @param group  DOCUMENT / ISSUE / TASK / FEEDBACK / TEAM / RECRUIT
     * @param mode   INSTANT(즉시) / DIGEST(요약) / OFF(끄기)
     * @param locked true면 바꿀 수 없음 (ISSUE_ASSIGNED)
     */
    public record Item(String type, String group, String mode, boolean locked) {
    }

    /**
     * @param start 꺼져 있으면 null (HH:mm)
     */
    public record Dnd(boolean enabled, String start, String end) {
    }
}
