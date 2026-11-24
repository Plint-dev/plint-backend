package com.plint.domain.servicefeedback.dto;

import java.time.OffsetDateTime;

/**
 * 내가 보낸 Plint 피드백 한 건
 */
public record MyServiceFeedbackResponse(Long serviceFeedbackId, String kind, String content,
                                        OffsetDateTime createdAt) {
}
