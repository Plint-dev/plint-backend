package com.plint.global.security;

/**
 * JWT로 인증된 회원. 컨트롤러에서 {@code @AuthenticationPrincipal LoginUser loginUser}로 받음
 */
public record LoginUser(Long id) {
}
