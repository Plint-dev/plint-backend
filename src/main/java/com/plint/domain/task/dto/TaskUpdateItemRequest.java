package com.plint.domain.task.dto;

import java.util.Map;

/**
 * @param action   CHECKED / KEEP / REWORK / POSTPONE / KEEP_OVERLAP / EXCLUDE(이번에 빼기) / INCLUDE(다시 넣기)
 * @param proposed 고친 제안값 (title · description · role · assigneeId · startDate · endDate 중 보낸 것만)
 */
public record TaskUpdateItemRequest(String action, Map<String, Object> proposed) {
}
