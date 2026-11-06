package com.plint.domain.matching.dto;

import java.util.List;

/**
 * 팀 찾기 프로필 저장 (MAT-08). 통째로 바꿈
 *
 * @param roles          PLANNER / FRONTEND / BACKEND / DESIGN / QA 중 1개 이상
 * @param availableHours 가능 시간 (예: "주 12시간 · 평일 저녁"). "주 N시간"을 공고 주당 시간과 비교
 * @param githubUrl      GitHub을 연결했으면 무시 (연결한 계정 주소 유지)
 */
public record ProfileRequest(
        List<String> roles,
        List<String> skills,
        String availableHours,
        String workType,
        String portfolioUrl,
        String githubUrl
) {
}
