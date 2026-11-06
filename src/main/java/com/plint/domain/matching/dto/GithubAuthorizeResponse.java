package com.plint.domain.matching.dto;

/**
 * 프로필 GitHub 연결 시작 (MAT-09)
 *
 * @param authorizeUrl GitHub 인증 주소 (read:user 권한만)
 */
public record GithubAuthorizeResponse(String authorizeUrl) {
}
