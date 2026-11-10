package com.plint.domain.matching.dto;

import java.util.List;

/**
 * 팀 찾기 프로필 (MAT-07)
 *
 * @param exists          프로필을 만들었는지 (역할이 하나 이상 있으면 만든 것)
 * @param githubConnected GitHub 계정을 연결(인증)했는지. 연결하면 githubUrl · githubLogin이 채워짐
 */
public record ProfileResponse(
        boolean exists,
        String name,
        String email,
        List<String> roles,
        List<String> skills,
        String availableHours,
        String workType,
        String portfolioUrl,
        String githubUrl,
        String githubLogin,
        boolean githubConnected
) {
}
