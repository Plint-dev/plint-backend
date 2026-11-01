package com.plint.infra.oauth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * application.yml의 oauth.google.* 설정 (Google Cloud Console의 OAuth 클라이언트)
 */
@ConfigurationProperties(prefix = "oauth.google")
public record GoogleOAuthProperties(
        String clientId,
        String clientSecret,
        String redirectUri // Google이 로그인 후 돌려보낼 주소 (AUTH-06)
) {
}
