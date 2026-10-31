package com.plint.domain.auth.dto;

/**
 * 인증 코드를 받는 이유
 */
public enum EmailCodePurpose {
    SIGNUP,
    ADD_PASSWORD // Google 계정에 비밀번호 추가 (#12에서 처리)
}
