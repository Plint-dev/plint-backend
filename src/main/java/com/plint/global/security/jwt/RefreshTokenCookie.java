package com.plint.global.security.jwt;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Refresh Token을 담는 httpOnly 쿠키. 재발급 · 로그아웃(/api/v1/auth/**)에서만 보내지도록 경로를 좁힘
 */
@Component
@RequiredArgsConstructor
public class RefreshTokenCookie {

    public static final String NAME = "refreshToken";
    private static final String PATH = "/api/v1/auth";

    private final JwtProperties properties;

    public ResponseCookie create(String refreshToken) {
        return ResponseCookie.from(NAME, refreshToken)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Lax")
                .path(PATH)
                .maxAge(properties.refreshTokenValidity())
                .build();
    }

    /**
     * 로그아웃 · 재발급 실패 시 브라우저의 쿠키를 지움 (같은 이름 · 경로, 유효 시간 0)
     */
    public ResponseCookie delete() {
        return ResponseCookie.from(NAME, "")
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Lax")
                .path(PATH)
                .maxAge(0)
                .build();
    }
}
