package com.plint.infra.oauth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * application.yml의 oauth.github.* 설정 (팀 찾기 프로필 GitHub 연결용 GitHub OAuth App)
 */
@ConfigurationProperties(prefix = "oauth.github")
public record GithubOAuthProperties(
        String clientId,
        String clientSecret,
        String redirectUri // GitHub이 인증 후 돌려보낼 주소 (MAT-10)
) {

    public boolean configured() {
        return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank()
                && redirectUri != null && !redirectUri.isBlank();
    }
}
