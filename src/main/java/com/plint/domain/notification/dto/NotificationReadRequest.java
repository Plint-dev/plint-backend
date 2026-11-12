package com.plint.domain.notification.dto;

import java.util.List;

/**
 * @param ids 읽음 처리할 알림 (비우거나 안 보내면 전부)
 */
public record NotificationReadRequest(List<Long> ids) {
}
