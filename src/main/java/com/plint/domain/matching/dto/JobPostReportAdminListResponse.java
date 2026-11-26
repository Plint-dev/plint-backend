package com.plint.domain.matching.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 운영자용 모집 공고 신고 목록. 최신순
 */
public record JobPostReportAdminListResponse(List<Item> items, int page, int size, long totalElements,
                                             int totalPages, boolean hasNext) {

    /**
     * @param postTitle     공고 제목 (제목 없이 올린 예전 공고는 null)
     * @param postStatus    OPEN · CLOSED · DRAFT
     * @param reportCount   이 공고가 받은 신고 수 (같은 공고 신고가 몇 건인지)
     * @param reporterEmail 신고한 사람 이메일 (확인할 때 연락)
     */
    public record Item(Long reportId, Long postId, String postTitle, String teamName, String postStatus,
                       int reportCount, String reason, String reporterEmail, OffsetDateTime createdAt) {
    }
}
