package com.plint.domain.matching.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.plint.domain.matching.dto.JobPostRequest.RoleCount;

/**
 * 우리 팀 공고 (MAT-02). 임시 저장 포함
 *
 * @param status            DRAFT / OPEN / CLOSED
 * @param applicationCounts 단계별 지원자 수 (APPLIED · DOC_PASSED · INTERVIEW · ACCEPTED · REJECTED, 없으면 0)
 */
public record TeamJobPostResponse(
        Long postId,
        List<RoleCount> roles,
        String status,
        LocalDate deadline,
        Map<String, Integer> applicationCounts
) {
}
