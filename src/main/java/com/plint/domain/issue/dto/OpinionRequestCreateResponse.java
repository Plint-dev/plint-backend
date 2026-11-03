package com.plint.domain.issue.dto;

import java.util.List;

public record OpinionRequestCreateResponse(
        Long requestId,
        List<Long> opinionIds, // 받는 사람마다 만든 빈 의견
        String issueStatus
) {
}
