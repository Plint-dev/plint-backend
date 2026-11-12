package com.plint.domain.task.dto;

import java.util.Map;

/**
 * @param status PENDING / SKIPPED
 */
public record TaskUpdateItemResponse(Long itemId, String status, String action, Map<String, Object> proposed,
                                     int remainingChecks) {
}
