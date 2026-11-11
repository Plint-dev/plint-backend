package com.plint.domain.feedback.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.feedback.repository.FeedbackRepository.Unclassified;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 피드백 한 묶음(최대 30건)을 LLM 한 번으로 분류. 답에서 빠진 피드백은 다음 실행 때 다시 분류됨
 */
@Component
@RequiredArgsConstructor
public class FeedbackClassifier {

    private static final long MAX_TOKENS = 4000;
    private static final Set<String> CATEGORIES = Set.of("BUG", "INCONVENIENCE", "SUGGESTION", "POSITIVE");
    private static final int TOPIC_LIMIT = 100; // feedback_topics.name

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;

    /**
     * @param category 스팸이면 null
     * @param topic    스팸이면 null
     */
    public record Result(Long feedbackId, boolean spam, String category, String topic) {
    }

    public List<Result> classify(List<String> topics, List<Unclassified> feedbacks) {
        String answer = claudeClient.askJson(FeedbackClassifyPrompt.SYSTEM, FeedbackClassifyPrompt.user(topics, feedbacks),
                FeedbackClassifyPrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            throw new AiCallException("피드백 분류 답을 JSON으로 읽지 못함", e);
        }
        List<Result> results = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (JsonNode item : json.path("results")) {
            int number = item.path("feedback").asInt(-1);
            if (number < 1 || number > feedbacks.size() || !seen.add(number)) {
                continue;
            }
            Long feedbackId = feedbacks.get(number - 1).feedbackId();
            if (item.path("spam").asBoolean(false)) {
                results.add(new Result(feedbackId, true, null, null));
                continue;
            }
            String category = item.path("category").asString("");
            String topic = item.path("topic").asString("").strip();
            if (!CATEGORIES.contains(category) || topic.isEmpty()) {
                continue; // 모양이 틀린 답은 버리고 다음에 다시
            }
            results.add(new Result(feedbackId, false, category,
                    topic.length() > TOPIC_LIMIT ? topic.substring(0, TOPIC_LIMIT) : topic));
        }
        return results;
    }
}
