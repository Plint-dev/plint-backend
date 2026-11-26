package com.plint.domain.matching.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 모집 공고 목록 (MAT-03). page는 1부터
 */
public record JobPostListResponse(
        List<Item> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {

    /**
     * @param title   공고 제목 (제목이 생기기 전 공고는 null)
     * @param match   역할 · 기술 · 진행 방식 중 내 프로필과 맞는 수
     * @param applied 내가 이미 지원했는지
     * @param createdAt 공고 작성 시각
     * @param viewCount 조회 수
     */
    public record Item(Long postId, String title, String teamName, List<PostRole> roles, String workType,
                       Period period, List<String> skills, Match match, LocalDate deadline,
                       boolean applied, OffsetDateTime createdAt, int viewCount) {
    }

    public record Match(int matched, int total) {
    }
}
