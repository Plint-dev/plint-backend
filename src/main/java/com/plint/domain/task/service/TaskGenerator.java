package com.plint.domain.task.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.task.service.TaskGeneratePrompt.Requirement;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 요구사항으로 태스크 내용 · 직무 · 예상 일수를 AI에게 받음. 요구사항이 많으면 나눠서 물어보고,
 * 읽을 수 없는 답은 한 번 더 물어본 뒤 그래도 틀리면 실패
 */
@Component
@RequiredArgsConstructor
public class TaskGenerator {

    static final int CHUNK = 20;
    private static final long MAX_TOKENS = 6_000;
    private static final Set<String> ROLES = Set.of("FRONTEND", "BACKEND", "DESIGN", "QA", "PLANNER");
    private static final int TITLE_LIMIT = 200;
    private static final int MAX_DAYS = 10;

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;

    /**
     * @param requirementId 입력 요구사항 중 하나
     * @param days          1~10
     */
    public record Generated(Long requirementId, String title, String description, String role, int days) {
    }

    /**
     * @param requirements 요구사항 번호(R-03) → 요구사항 id
     */
    public List<Generated> generate(List<Requirement> requirements, Map<String, Long> ids, List<String> roles) {
        List<Generated> all = new ArrayList<>();
        for (int from = 0; from < requirements.size(); from += CHUNK) {
            List<Requirement> chunk = requirements.subList(from, Math.min(from + CHUNK, requirements.size()));
            List<Generated> generated = ask(chunk, ids, roles);
            if (generated == null) {
                generated = ask(chunk, ids, roles);
            }
            if (generated == null) {
                throw new AiCallException("태스크 생성 답의 모양이 맞지 않음");
            }
            all.addAll(generated);
        }
        return all;
    }

    // 쓸 수 없는 답이면 null. 모르는 요구사항 번호 · 빈 제목은 그 태스크만 버림
    private List<Generated> ask(List<Requirement> chunk, Map<String, Long> ids, List<String> roles) {
        String answer = claudeClient.askJson(TaskGeneratePrompt.SYSTEM, TaskGeneratePrompt.user(chunk, roles),
                TaskGeneratePrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            return null;
        }
        if (!json.path("tasks").isArray()) {
            return null;
        }
        List<Generated> generated = new ArrayList<>();
        for (JsonNode item : json.path("tasks")) {
            Long requirementId = ids.get(item.path("requirement").asString("").strip());
            String title = item.path("title").asString("").strip();
            String role = item.path("role").asString("");
            if (requirementId == null || title.isEmpty() || !ROLES.contains(role)) {
                continue;
            }
            String description = item.path("description").asString("").strip();
            int days = Math.clamp(item.path("days").asInt(1), 1, MAX_DAYS);
            generated.add(new Generated(requirementId, title.length() > TITLE_LIMIT ? title.substring(0, TITLE_LIMIT)
                    : title, description.isEmpty() ? null : description, role, days));
        }
        return generated;
    }
}
