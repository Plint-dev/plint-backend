package com.plint.domain.matching.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 지원자 목록 (MAT-14)
 *
 * @param counts 단계 탭별 숫자 (APPLIED · DOC_PASSED · INTERVIEW · ACCEPTED · REJECTED)
 */
public record ApplicantListResponse(Map<String, Integer> counts, List<Item> items) {

    /**
     * @param skills    지원 시점 프로필의 기술
     * @param interview 확정된 면접 시간 (없으면 null)
     */
    public record Item(Long applicationId, String name, String role, List<String> skills, LocalDate appliedAt,
                       InterviewSlotResponse interview) {
    }
}
