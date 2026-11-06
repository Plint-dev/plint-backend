package com.plint.domain.matching.dto;

/**
 * 공고 작성 · 수정 결과 (MAT-01 · MAT-05)
 *
 * @param status DRAFT / OPEN / CLOSED
 */
public record JobPostStatusResponse(Long postId, String status) {
}
