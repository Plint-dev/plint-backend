package com.plint.domain.teamrule.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.teamrule.repository.RuleCheckRepository.Candidate;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 규칙 하나와 후보 요구사항들을 LLM 한 번으로 판정. 위반 · 확신 기준을 넘은 것만 돌려줌
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RuleJudge {

    static final double MIN_CONFIDENCE = 0.7;
    private static final long MAX_TOKENS = 4000;
    private static final Set<String> SEVERITIES = Set.of("HIGH", "MEDIUM", "LOW");
    private static final int TITLE_LIMIT = 200; // issues.title

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;

    public record Violation(Candidate requirement, double confidence, String severity, String title, String reason) {
    }

    public List<Violation> judge(String rule, String category, List<Candidate> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        String answer = claudeClient.askJson(RuleJudgePrompt.SYSTEM, RuleJudgePrompt.user(rule, category, candidates),
                RuleJudgePrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            throw new AiCallException("규칙 판정 답을 JSON으로 읽지 못함", e);
        }
        List<Violation> violations = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (JsonNode item : json.path("judgments")) {
            int number = item.path("requirement").asInt(-1);
            if (number < 1 || number > candidates.size() || !seen.add(number)) {
                continue; // 없는 번호 · 같은 요구사항에 두 번 답한 것은 버림
            }
            double confidence = item.path("confidence").asDouble(0);
            if (!item.path("violates").asBoolean(false) || confidence < MIN_CONFIDENCE) {
                continue;
            }
            Candidate candidate = candidates.get(number - 1);
            String severity = item.path("severity").asString("");
            String reason = item.path("reason").asString("").strip();
            violations.add(new Violation(candidate, confidence, SEVERITIES.contains(severity) ? severity : "LOW",
                    title(item, candidate, rule), reason.isEmpty() ? null : reason));
        }
        log.info("규칙 판정: candidates={} violations={}", candidates.size(), violations.size());
        return violations;
    }

    // 제목이 없으면 "요구사항 ↔ 규칙"
    private static String title(JsonNode item, Candidate candidate, String rule) {
        String title = item.path("title").asString("").strip();
        if (title.isEmpty()) {
            title = candidate.text() + " ↔ " + rule;
        }
        return title.length() > TITLE_LIMIT ? title.substring(0, TITLE_LIMIT - 1) + "…" : title;
    }
}
