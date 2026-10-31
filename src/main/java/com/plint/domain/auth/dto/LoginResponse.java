package com.plint.domain.auth.dto;

public record LoginResponse(
        String accessToken,
        UserSummaryResponse user,
        NextStep next,
        Long teamId,    // 들어갈 팀 (없으면 null)
        Long projectId  // 들어갈 프로젝트 (없으면 null)
) {
}
