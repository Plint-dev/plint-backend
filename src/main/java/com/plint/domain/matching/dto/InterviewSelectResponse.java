package com.plint.domain.matching.dto;

/**
 * @param status  SELECTED
 * @param eventId 자동으로 만든 팀 일정 (면접 시간을 연 프로젝트가 없으면 null)
 */
public record InterviewSelectResponse(Long slotId, String status, Long eventId) {
}
