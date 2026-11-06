package com.plint.domain.matching.dto;

import java.util.List;

/**
 * 고를 수 있는 면접 시간 (MAT-19). 시작 시각이 지난 OPEN 시간은 EXPIRED로 보임
 *
 * @param selectedSlotId 고른 면접 시간 (없으면 null)
 */
public record InterviewSlotListResponse(List<InterviewSlotResponse> slots, Long selectedSlotId) {
}
