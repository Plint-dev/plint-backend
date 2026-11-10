package com.plint.domain.matching.dto;

/**
 * 지원 단계 변경 (MAT-16)
 *
 * @param status DOC_PASSED / INTERVIEW / ACCEPTED / REJECTED
 */
public record StageRequest(String status) {
}
