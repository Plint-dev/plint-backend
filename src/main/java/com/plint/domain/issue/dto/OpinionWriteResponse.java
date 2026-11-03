package com.plint.domain.issue.dto;

import java.time.OffsetDateTime;

public record OpinionWriteResponse(
        Long opinionId,
        OffsetDateTime answeredAt // 쓴 · 고친 시각
) {
}
