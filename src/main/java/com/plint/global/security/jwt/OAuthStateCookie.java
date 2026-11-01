package com.plint.global.security.jwt;

import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Google 로그인을 시작한 브라우저에 state를 남기는 httpOnly 쿠키.
 * 콜백에서 쿼리의 state와 같아야 통과 → 남의 로그인 결과 주소를 열게 해도 로그인되지 않음 (로그인 CSRF 방지)
 */
@Component
@RequiredArgsConstructor
public class OAuthStateCookie {

    public static final String NAME = "oauthState";
    private static final String PATH = "/api/v1/auth/oauth2/google";

    private final JwtProperties properties;

    public ResponseCookie create(String state, Duration maxAge) {
        return build(state, maxAge);
    }

    public ResponseCookie delete() {
        return build("", Duration.ZERO);
    }

    // Google에서 돌아오는 요청(다른 사이트에서 온 이동)에도 실려야 해서 Lax
    private ResponseCookie build(String value, Duration maxAge) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Lax")
                .path(PATH)
                .maxAge(maxAge)
                .build();
    }
}
