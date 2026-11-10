package com.plint.domain.matching.dto;

import java.time.OffsetDateTime;

/**
 * 면접 시간
 *
 * @param mode   ONLINE / OFFLINE
 * @param status OPEN / SELECTED / EXPIRED
 */
public record InterviewSlotResponse(Long slotId, OffsetDateTime startAt, int durationMin, String mode, String location,
                                    String status) {
}
