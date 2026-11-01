package com.plint.infra.oauth;

/**
 * Google ID 토큰에서 꺼낸 회원 정보
 */
public record GoogleUser(
        String sub, // Google 계정 고유 id
        String email,
        boolean emailVerified,
        String name
) {
}
