package com.plint.domain.matching.dto;

/**
 * @param status DRAFT(임시 저장) / APPLIED
 */
public record ApplicationStatusResponse(Long applicationId, String status) {
}
