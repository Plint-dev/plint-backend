package com.plint.domain.matching.dto;

import java.time.LocalDate;
import java.util.List;

import com.plint.domain.matching.dto.JobPostRequest.RoleCount;

/**
 * 모집 공고 수정 · 마감 (MAT-05). 보낸 칸만 바뀜 (null = 그대로)
 *
 * @param title  공고 제목 (60자 이하, 올린 공고는 비울 수 없음)
 * @param status OPEN (임시 저장한 공고 올리기) / CLOSED (모집 마감)
 */
public record JobPostUpdateRequest(
        List<RoleCount> roles,
        String title,
        String intro,
        String stage,
        LocalDate periodStart,
        LocalDate periodEnd,
        Integer hoursPerWeek,
        String workType,
        List<String> skills,
        List<String> questions,
        Boolean hasInterview,
        LocalDate deadline,
        String status
) {
}
