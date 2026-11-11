package com.plint.domain.matching.service;

/**
 * 지원 단계를 바꾼 결과 (MAT-16). 커밋 뒤 지원자 메일에 씀
 *
 * @param inviteId    합격으로 생긴 팀 초대 (없으면 null)
 * @param inviteToken 그 초대의 토큰 (메일의 초대 수락 링크)
 * @param email       지원서에 들어간 지원자 이메일
 */
public record StageChange(Long applicationId, String status, Long inviteId, String inviteToken, String email,
                          String teamName, String role, boolean hasInterview) {
}
