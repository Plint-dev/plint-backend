package com.plint.domain.version.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.version.service.VersionMatchPrompt.Pair;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 유사도가 애매한 짝을 LLM으로 판단. 답에서 빠진 짝은 확신 0(사람 확인)으로 둠
 */
@Component
@RequiredArgsConstructor
public class VersionMatchJudge {

    static final int BATCH = 20;
    private static final long MAX_TOKENS = 4000;

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;

    /**
     * @param choice     SAME_EDITED / NEW
     * @param confidence 0 ~ 1
     */
    public record Verdict(String choice, double confidence) {
    }

    /**
     * @return pairs와 같은 순서
     */
    public List<Verdict> judge(List<Pair> pairs) {
        List<Verdict> verdicts = new ArrayList<>();
        for (int from = 0; from < pairs.size(); from += BATCH) {
            verdicts.addAll(judgeBatch(pairs.subList(from, Math.min(from + BATCH, pairs.size()))));
        }
        return verdicts;
    }

    private List<Verdict> judgeBatch(List<Pair> batch) {
        String answer = claudeClient.askJson(VersionMatchPrompt.SYSTEM, VersionMatchPrompt.user(batch),
                VersionMatchPrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            throw new AiCallException("새 버전 매칭 답을 JSON으로 읽지 못함", e);
        }
        Map<Integer, Verdict> byPair = new HashMap<>();
        for (JsonNode item : json.path("matches")) {
            int pair = item.path("pair").asInt(-1);
            String choice = item.path("choice").asString("");
            if (pair < 1 || pair > batch.size() || !(choice.equals("SAME_EDITED") || choice.equals("NEW"))) {
                continue;
            }
            double confidence = Math.max(0, Math.min(1, item.path("confidence").asDouble(0)));
            byPair.putIfAbsent(pair, new Verdict(choice, confidence));
        }
        List<Verdict> verdicts = new ArrayList<>();
        for (int i = 1; i <= batch.size(); i++) {
            verdicts.add(byPair.getOrDefault(i, new Verdict("SAME_EDITED", 0)));
        }
        return verdicts;
    }
}
