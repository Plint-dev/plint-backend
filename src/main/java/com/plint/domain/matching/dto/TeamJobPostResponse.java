package com.plint.domain.matching.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.plint.domain.matching.dto.JobPostRequest.RoleCount;

/**
 * 우리 팀 공고 (MAT-02). 임시 저장 포함, 게시 중 → 임시 저장 → 마감 순, 그 안에서 최근 순
 *
 * @param title             공고 제목 (임시 저장 · 제목이 생기기 전 공고는 null)
 * @param status            DRAFT / OPEN / CLOSED
 * @param applicationCounts 단계별 지원자 수 (APPLIED · DOC_PASSED · INTERVIEW · ACCEPTED · REJECTED, 없으면 0)
 */
public record TeamJobPostResponse(
        Long postId,
        String title,
        List<RoleCount> roles,
        String status,
        LocalDate deadline,
        Map<String, Integer> applicationCounts
) {
}
