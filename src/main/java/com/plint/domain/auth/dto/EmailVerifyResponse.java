package com.plint.domain.auth.dto;

public record EmailVerifyResponse(
        String accessToken,
        UserSummaryResponse user,
        NextStep next
) {
}
