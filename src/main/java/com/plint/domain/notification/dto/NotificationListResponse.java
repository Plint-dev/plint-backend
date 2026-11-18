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
     * @param link        이동할 화면(screen)과 대상 id (teamId · projectId · issueId 등)
     * @param teamName    알림이 속한 팀 이름. 팀 알림이 아니거나 팀이 삭제됐으면 null (APPLICATION_STAGE는 payload의 팀 이름)
     * @param projectName 알림이 속한 프로젝트 이름. 프로젝트 알림이 아니거나 프로젝트가 삭제됐으면 null
     */
    public record Item(Long notificationId, String type, String title, Map<String, Object> link, String teamName,
                       String projectName, boolean read, OffsetDateTime createdAt) {
    }
}
