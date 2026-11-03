package com.plint.domain.issue.dto;

import java.time.LocalDate;

/**
 * 나에게 온 의견 요청 (ISS-08)
 *
 * @param requester 요청한 관리자
 * @param answered  의견을 썼는지
 */
public record MyOpinionRequestResponse(
        Long opinionId,
        Long issueId,
        String label,
        String title,
        String requester,
        String content,
        LocalDate deadline,
        boolean answered
) {
}
