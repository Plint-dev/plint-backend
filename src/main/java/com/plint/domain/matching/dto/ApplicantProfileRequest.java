package com.plint.domain.matching.dto;

import java.util.List;

/**
 * 지원용 프로필 추가 · 수정 (통째로 바꿈). 칸 규칙은 MAT-08과 같음
 *
 * @param title 목록에서 구분할 이름 (예: "백엔드용"), 50자까지
 */
public record ApplicantProfileRequest(
        String title,
        List<String> roles,
        List<String> skills,
        String availableHours,
        String workType,
        String portfolioUrl,
        String githubUrl
) {

    public ProfileRequest fields() {
        return new ProfileRequest(roles, skills, availableHours, workType, portfolioUrl, githubUrl);
    }
}
