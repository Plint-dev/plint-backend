package com.plint.domain.matching.dto;

/**
 * 공고 신고 (MAT-26)
 *
 * @param reason 신고 사유 (선택, 500자 이하)
 */
public record JobPostReportRequest(String reason) {
}
