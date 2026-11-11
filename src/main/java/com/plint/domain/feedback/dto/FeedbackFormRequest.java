package com.plint.domain.feedback.dto;

/**
 * 공개 폼으로 피드백 보내기 (FDB-05)
 *
 * @param content 피드백 (5 ~ 2000자)
 */
public record FeedbackFormRequest(String content) {
}
