package com.plint.domain.matching.dto;

/**
 * @param inviteId ACCEPTED일 때 생긴 팀 초대 ID (이미 팀에 있거나 다른 단계면 null)
 * @param mailSent 지원자에게 단계 변경 메일을 보냈는지. false면 "단계는 변경되었으나 지원자 이메일 알림 발송에 실패했습니다."
 */
public record StageResponse(Long applicationId, String status, Long inviteId, boolean mailSent) {
}
