package com.plint.domain.matching.dto;

import java.util.List;

/**
 * @param warnings 프로젝트 팀 일정과 겹치는 시간 (slotIndex는 보낸 slots의 0부터 순서)
 */
public record InterviewSlotCreateResponse(List<Long> slotIds, List<Warning> warnings) {

    public record Warning(int slotIndex, String conflict) {
    }
}
