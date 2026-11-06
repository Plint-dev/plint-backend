package com.plint.domain.matching.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 면접 시간 열기 (MAT-18)
 *
 * @param projectId   헤더에서 고른 프로젝트. 지원자가 시간을 고르면 이 프로젝트에 면접 일정을 만들고, 겹침 경고도 이 프로젝트 일정으로 확인
 * @param slots       시작 시각 1개 이상
 * @param durationMin 30 / 45 / 60
 * @param mode        ONLINE(화상) / OFFLINE
 * @param location    화상 링크 또는 주소
 */
public record InterviewSlotRequest(
        Long projectId,
        List<OffsetDateTime> slots,
        Integer durationMin,
        String mode,
        String location
) {
}
