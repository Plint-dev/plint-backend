package com.plint.domain.matching.dto;

/**
 * @param inviteId ACCEPTED일 때 생긴 팀 초대 ID (이미 팀에 있거나 다른 단계면 null)
 */
public record StageResponse(Long applicationId, String status, Long inviteId) {
}
