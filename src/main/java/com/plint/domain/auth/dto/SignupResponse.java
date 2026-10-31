package com.plint.domain.auth.dto;

public record SignupResponse(
        Long userId,
        boolean emailVerified,
        NextStep next
) {
}
