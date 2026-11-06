package com.plint.domain.matching.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 지원서 상세 (MAT-15)
 *
 * @param profile        지원 시점 프로필. email은 대표 관리자와 지원자 본인에게만
 * @param notes          팀원 메모 (팀에게만, 지원자에게는 빈 배열)
 * @param interviewSlots 열린 · 확정된 면접 시간
 * @param appliedAt      제출 시각 (임시 저장이면 null)
 */
public record ApplicationDetailResponse(
        Long applicationId,
        Long postId,
        String status,
        String role,
        Profile profile,
        List<Answer> answers,
        List<Note> notes,
        List<InterviewSlotResponse> interviewSlots,
        OffsetDateTime appliedAt
) {

    public record Profile(String name, String email, List<String> roles, List<String> skills, String availableHours,
                          String workType, String portfolioUrl, String githubUrl) {
    }

    public record Answer(int index, String question, String answer) {
    }

    public record Note(Long noteId, String author, String body, OffsetDateTime createdAt) {
    }
}
