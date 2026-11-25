package com.plint.domain.matching.dto;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * 모집 공고 작성 (MAT-01). 임시 저장(publish false)은 빈 칸을 허용하고, 올릴 때(publish true) 필수 칸을 모두 검사
 *
 * @param title       공고 제목 (60자 이하, 올릴 때 필수)
 * @param periodStart 프로젝트 시작 달 'YYYY-MM' (null = 미정)
 * @param periodEnd   프로젝트 끝 달 'YYYY-MM' (null = 미정)
 * @param workType ONLINE / OFFLINE / BOTH
 * @param questions 팀 질문 최대 3개
 */
public record JobPostRequest(
        List<RoleCount> roles,
        String title,
        String intro,
        YearMonth periodStart,
        YearMonth periodEnd,
        String workType,
        List<String> skills,
        List<String> questions,
        Boolean hasInterview,
        LocalDate deadline,
        Boolean publish
) {

    /**
     * @param role PLANNER / FRONTEND / BACKEND / DESIGN / QA
     */
    public record RoleCount(String role, Integer headcount) {
    }
}
