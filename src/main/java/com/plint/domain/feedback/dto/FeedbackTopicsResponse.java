package com.plint.domain.feedback.dto;

import java.util.List;

/**
 * 피드백 주제 (FDB-02)
 *
 * @param spamExcluded 빠진 스팸 수
 * @param classifying  AI 분류가 진행 중인지
 */
public record FeedbackTopicsResponse(List<Topic> topics, int spamExcluded, boolean classifying) {

    /**
     * @param count 스팸을 뺀 건수
     * @param surge 최근 24시간 건수 ≥ 그 전 7일 하루 평균 × 2 그리고 10건 이상
     */
    public record Topic(Long topicId, String name, int count, boolean surge) {
    }
}
