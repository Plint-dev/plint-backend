package com.plint.domain.matching.dto;

/**
 * 공고의 모집 역할 (지원할 때 postRoleId로 고름)
 */
public record PostRole(Long postRoleId, String role, int headcount) {
}
