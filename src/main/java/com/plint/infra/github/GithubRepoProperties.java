package com.plint.infra.github;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * application.yml의 github.repo.* 설정 (프로젝트 GitHub 저장소 연결). 값은 환경변수로만 넣음
 *
 * @param tokenKey   저장소 토큰 · 웹훅 시크릿 암호화 키 (AES-256, base64로 쓴 32바이트)
 * @param webhookUrl GitHub이 PR 이벤트를 보낼 이 서버 주소
 */
@ConfigurationProperties(prefix = "github.repo")
public record GithubRepoProperties(String tokenKey, String webhookUrl) {

    public boolean webhookConfigured() {
        return webhookUrl != null && !webhookUrl.isBlank();
    }
}
