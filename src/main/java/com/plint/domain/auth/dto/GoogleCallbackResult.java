package com.plint.domain.auth.dto;

/**
 * 서비스 → 컨트롤러 전달용. 실패하면 refreshToken은 null
 */
public record GoogleCallbackResult(
        String redirectUrl,
        String refreshToken
) {
}
