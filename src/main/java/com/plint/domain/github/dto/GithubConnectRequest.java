package com.plint.domain.github.dto;

/**
 * @param owner       저장소 소유자 (개인 또는 조직)
 * @param name        저장소 이름
 * @param accessToken GitHub 토큰 (저장소 읽기 · 웹훅 관리 권한). 암호화해 저장하고 응답에는 넣지 않음
 */
public record GithubConnectRequest(String owner, String name, String accessToken) {
}
