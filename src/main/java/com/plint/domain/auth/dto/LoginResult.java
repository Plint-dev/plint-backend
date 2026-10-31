package com.plint.domain.auth.dto;

/**
 * 서비스 → 컨트롤러 전달용. Refresh Token은 응답 본문이 아니라 쿠키로 내려감
 */
public record LoginResult(
        EmailVerifyResponse response,
        String refreshToken
) {
}
