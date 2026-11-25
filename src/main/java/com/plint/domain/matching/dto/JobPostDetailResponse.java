package com.plint.domain.matching.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 모집 공고 상세 (MAT-04)
 *
 * @param title        공고 제목 (임시 저장 · 제목이 생기기 전 공고는 null)
 * @param status       DRAFT / OPEN / CLOSED
 * @param matchDetail  조건별로 내 프로필과 맞는지
 * @param isMyTeamPost 요청한 사람이 이 공고 팀의 멤버인지 (true면 지원 · 신고 버튼을 숨김)
 */
public record JobPostDetailResponse(
        Long postId,
        String title,
        String teamName,
        String intro,
        List<PostRole> roles,
        String stage,
        String workType,
        Integer hoursPerWeek,
        Period period,
        List<String> skills,
        List<String> questions,
        boolean hasInterview,
        LocalDate deadline,
        String status,
        MatchDetail matchDetail,
        boolean applied,
        boolean isMyTeamPost
) {

    public record MatchDetail(boolean role, boolean skills, boolean hours, boolean workType) {
    }
}
