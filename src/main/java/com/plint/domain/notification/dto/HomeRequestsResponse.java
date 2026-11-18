package com.plint.domain.notification.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 홈 "내 요청 건" (NOTI-03). 나에게 온 안 읽은 의견 요청 · 이슈 담당 지정 · 태스크 갱신안
 *
 * @param total 안 읽은 요청 건 전체 수 (items는 size개까지)
 */
public record HomeRequestsResponse(long total, List<Item> items) {

    /**
     * @param notificationId 열었을 때 이 id로 읽음 처리 (NOTI-02)
     * @param kind           OPINION_REQUEST / ISSUE_ASSIGNED / TASK_UPDATE
     * @param description    이슈 제목 또는 갱신안 변경 수 요약
     * @param link           이동할 화면(screen)과 대상 id (알림 목록과 같은 모양)
     */
    public record Item(Long notificationId, String kind, String title, String description, OffsetDateTime createdAt,
                       Map<String, Object> link) {
    }
}
