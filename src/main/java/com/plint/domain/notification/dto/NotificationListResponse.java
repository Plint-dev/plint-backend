package com.plint.domain.notification.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * @param unread 안 읽은 알림 수 (unreadOnly와 관계없이 전체)
 */
public record NotificationListResponse(int unread, List<Item> items, int page, int size, long totalElements,
                                       int totalPages, boolean hasNext) {

    /**
     * @param link 이동할 화면(screen)과 대상 id (teamId · projectId · issueId 등)
     */
    public record Item(Long notificationId, String type, String title, Map<String, Object> link, boolean read,
                       OffsetDateTime createdAt) {
    }
}
