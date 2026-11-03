package com.plint.domain.issue.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.issue.service.IssueOptionsPrompt.Input;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 이슈 하나로 관점별 입장 + 선택지 2~3개를 AI에게 받음. 모양이 틀린 답(선택지 2개 미만 · 관점 없음)은
 * 한 번 더 물어보고, 그래도 틀리면 실패
 */
@Component
@RequiredArgsConstructor
public class IssueOptionGenerator {

    private static final long MAX_TOKENS = 2_000;
    private static final Set<String> VIEWS = Set.of("UX", "DEV", "SECURITY", "PLANNING");
    private static final int MAX_OPTIONS = 3;
    private static final int MAX_POINTS = 3;
    private static final int TITLE_LIMIT = 200;

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;

    public record Perspective(String view, String position, String risk) {
    }

    public record Option(String title, List<String> pros, List<String> cons) {
    }

    public record Generated(List<Perspective> perspectives, List<Option> options) {
    }

    public Generated generate(Input input) {
        Generated generated = ask(input);
        if (generated == null) {
            generated = ask(input);
        }
        if (generated == null) {
            throw new AiCallException("참고 선택지 답의 모양이 맞지 않음");
        }
        return generated;
    }

    // 쓸 수 없는 답이면 null
    private Generated ask(Input input) {
        String answer = claudeClient.askJson(IssueOptionsPrompt.SYSTEM, IssueOptionsPrompt.user(input),
                IssueOptionsPrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            return null;
        }

        List<Option> options = new ArrayList<>();
        for (JsonNode item : json.path("options")) {
            String title = item.path("title").asString("").strip();
            List<String> pros = points(item.path("pros"));
            List<String> cons = points(item.path("cons"));
            if (title.isEmpty() || title.length() > TITLE_LIMIT || pros.isEmpty() || cons.isEmpty()) {
                continue;
            }
            options.add(new Option(title, pros, cons));
        }
        if (options.size() < 2) {
            return null;
        }

        List<Perspective> perspectives = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : json.path("perspectives")) {
            String view = item.path("view").asString("");
            String position = item.path("position").asString("").strip();
            String risk = item.path("risk").asString("").strip();
            if (VIEWS.contains(view) && !position.isEmpty() && !risk.isEmpty() && seen.add(view)) {
                perspectives.add(new Perspective(view, position, risk));
            }
        }
        if (perspectives.isEmpty()) {
            return null;
        }
        return new Generated(perspectives, options.subList(0, Math.min(options.size(), MAX_OPTIONS)));
    }

    private static List<String> points(JsonNode array) {
        List<String> points = new ArrayList<>();
        for (JsonNode point : array) {
            String text = point.asString("").strip();
            if (!text.isEmpty() && points.size() < MAX_POINTS) {
                points.add(text);
            }
        }
        return points;
    }
}
