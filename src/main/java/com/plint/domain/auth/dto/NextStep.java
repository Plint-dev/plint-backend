package com.plint.domain.auth.dto;

/**
 * 가입 · 로그인 뒤 프론트엔드가 이동할 화면
 */
public enum NextStep {
    VERIFY_EMAIL,
    HOME,
    PENDING_APPROVAL,
    WAITING_INVITE,
    ONBOARDING
}
