package com.plint.domain.matching.dto;

import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 내 지원 현황 (MAT-13)
 *
 * @param title  공고 제목 (제목이 생기기 전 공고는 null)
 * @param status DRAFT / APPLIED / DOC_PASSED / INTERVIEW / ACCEPTED / REJECTED
 * @param action 지금 해야 할 일 (없으면 null)
 */
public record MyApplicationResponse(
        Long applicationId,
        Long postId,
        String title,
        String teamName,
        String role,
        String status,
        Action action
) {

    /**
     * @param kind        PICK_INTERVIEW(면접 시간 고르기) / JOIN_TEAM(팀 합류)
     * @param until       면접 시간을 고를 수 있는 마지막 날 (PICK_INTERVIEW)
     * @param inviteToken 팀 초대 토큰 (JOIN_TEAM)
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Action(String kind, LocalDate until, String inviteToken) {
    }
}
