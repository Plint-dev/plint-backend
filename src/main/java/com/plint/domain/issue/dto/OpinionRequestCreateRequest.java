package com.plint.domain.issue.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 의견 요청 보내기 (ISS-07)
 *
 * @param deadline 답 기한 (오늘 이후, 이슈 결정 기한보다 늦게는 안 됨)
 */
public record OpinionRequestCreateRequest(
        List<Long> userIds,
        String content,
        LocalDate deadline
) {
}
