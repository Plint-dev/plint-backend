package com.plint.domain.task.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.task.repository.TaskUpdateRepository.ChangedRequirement;
import com.plint.domain.task.repository.TaskUpdateRepository.TaskInfo;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 바뀐 요구사항으로 태스크 갱신안 항목을 AI에게 받음. 요구사항이 많으면 나눠서 물어보고,
 * 읽을 수 없는 답은 한 번 더 물어본 뒤 그래도 틀리면 실패. 입력에 없는 요구사항 · 태스크를 가리키는 항목은 버림
 */
@Component
@RequiredArgsConstructor
public class TaskUpdateGenerator {

    private static final int CHUNK = 10;
    private static final long MAX_TOKENS = 6_000;
    private static final Set<String> ROLES = Set.of("FRONTEND", "BACKEND", "DESIGN", "QA", "PLANNER");
    private static final int TITLE_LIMIT = 200;
    private static final int MAX_DAYS = 10;

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;

    /**
     * @param task MODIFY · DELETE 대상 (ADD면 null)
     */
    public record Proposal(String action, ChangedRequirement requirement, TaskInfo task, String title,
                           String description, String role, int days, String reason) {
    }

    public List<Proposal> generate(List<ChangedRequirement> requirements, List<TaskInfo> tasks, List<String> roles) {
        List<Proposal> all = new ArrayList<>();
        for (int from = 0; from < requirements.size(); from += CHUNK) {
            List<ChangedRequirement> chunk = requirements.subList(from, Math.min(from + CHUNK, requirements.size()));
            List<Proposal> proposals = ask(chunk, tasks, roles);
            if (proposals == null) {
                proposals = ask(chunk, tasks, roles);
            }
            if (proposals == null) {
                throw new AiCallException("태스크 갱신안 답의 모양이 맞지 않음");
            }
            all.addAll(proposals);
        }
        return all;
    }

    private List<Proposal> ask(List<ChangedRequirement> chunk, List<TaskInfo> tasks, List<String> roles) {
        String answer = claudeClient.askJson(TaskUpdatePrompt.SYSTEM, TaskUpdatePrompt.user(chunk, tasks, roles),
                TaskUpdatePrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            return null;
        }
        if (!json.path("items").isArray()) {
            return null;
        }
        Map<String, ChangedRequirement> byLabel = chunk.stream()
                .collect(Collectors.toMap(r -> "R-%02d".formatted(r.reqNo()), Function.identity()));
        List<Proposal> proposals = new ArrayList<>();
        for (JsonNode item : json.path("items")) {
            ChangedRequirement requirement = byLabel.get(item.path("requirement").asString("").strip());
            String action = item.path("action").asString("");
            if (requirement == null) {
                continue;
            }
            String title = cut(item.path("title").asString("").strip());
            String description = item.path("description").asString("").strip();
            String role = item.path("role").asString("");
            String reason = item.path("reason").asString("").strip();
            if ("ADD".equals(action)) {
                if (title.isEmpty() || !ROLES.contains(role)) {
                    continue;
                }
                proposals.add(new Proposal(action, requirement, null, title, blankToNull(description), role,
                        Math.clamp(item.path("days").asInt(1), 1, MAX_DAYS), blankToNull(reason)));
                continue;
            }
            String label = item.path("task").asString("").strip();
            TaskInfo task = tasks.stream()
                    .filter(t -> t.requirementId().equals(requirement.requirementId()) && t.label().equals(label))
                    .findFirst()
                    .orElse(null);
            if (task == null || (!"MODIFY".equals(action) && !"DELETE".equals(action))
                    || ("MODIFY".equals(action) && title.isEmpty())) {
                continue;
            }
            proposals.add(new Proposal(action, requirement, task, title, blankToNull(description), task.role(), 0,
                    blankToNull(reason)));
        }
        return proposals;
    }

    private static String cut(String title) {
        return title.length() > TITLE_LIMIT ? title.substring(0, TITLE_LIMIT) : title;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
