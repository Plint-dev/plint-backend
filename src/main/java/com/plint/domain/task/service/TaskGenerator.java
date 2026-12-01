package com.plint.domain.task.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.task.service.TaskGeneratePrompt.Requirement;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 요구사항으로 WBS처럼 잘게 나눈 태스크 내용 · 직무 · 예상 일수 · 앞 작업을 AI에게 받음. 요구사항이 많으면 나눠서 물어보고,
 * 읽을 수 없는 답은 한 번 더 물어본 뒤 그래도 틀리면 실패. 태스크가 하나도 없는 요구사항은 그것만 한 번 더 물어봄
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskGenerator {

    // 요구사항 하나에 태스크가 많아져 답이 길어지므로 한 번에 묻는 요구사항 수를 줄임
    static final int CHUNK = 8;
    private static final long MAX_TOKENS = 12_000;
    private static final int TITLE_LIMIT = 200;
    // WBS 작업 단위: 한 사람이 1~3일 안에 끝내는 크기
    static final int MAX_DAYS = 3;

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;

    /**
     * @param requirementId 입력 요구사항 중 하나
     * @param days          1~3
     * @param after         먼저 끝나야 하는 같은 요구사항 태스크의 목록 위치 (이 태스크보다 앞), 없으면 null
     */
    public record Generated(Long requirementId, String title, String description, String role, int days,
                            Integer after) {

        public Generated(Long requirementId, String title, String description, String role, int days) {
            this(requirementId, title, description, role, days, null);
        }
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
            append(all, generated);
            askMissing(all, chunk, ids, roles);
        }
        return all;
    }

    // AI가 뒤쪽 요구사항을 빼고 답을 끝내는 일이 있어, 태스크가 없는 요구사항만 한 번 더 물어봄
    private void askMissing(List<Generated> all, List<Requirement> chunk, Map<String, Long> ids, List<String> roles) {
        List<Requirement> missing = missing(all, chunk, ids);
        if (missing.isEmpty()) {
            return;
        }
        // 이미 만든 요구사항의 태스크가 또 생기지 않게 빠진 요구사항 번호만 인정
        Map<String, Long> missingIds = new HashMap<>();
        missing.forEach(requirement -> missingIds.put(requirement.label(), ids.get(requirement.label())));
        List<Generated> generated = ask(missing, missingIds, roles);
        if (generated != null) {
            append(all, generated);
        }
        List<Requirement> stillMissing = missing(all, missing, ids);
        if (!stillMissing.isEmpty()) {
            log.warn("태스크가 만들어지지 않은 요구사항: {}", stillMissing.stream().map(Requirement::label).toList());
        }
    }

    private static List<Requirement> missing(List<Generated> all, List<Requirement> requirements,
                                             Map<String, Long> ids) {
        Set<Long> made = all.stream().map(Generated::requirementId).collect(Collectors.toSet());
        return requirements.stream()
                .filter(requirement -> ids.containsKey(requirement.label()))
                .filter(requirement -> !made.contains(ids.get(requirement.label())))
                .toList();
    }

    // 앞 작업 위치를 이 답 안 기준에서 전체 목록 기준으로 바꿔 붙임
    private static void append(List<Generated> all, List<Generated> generated) {
        int offset = all.size();
        generated.forEach(task -> all.add(task.after() == null ? task : new Generated(task.requirementId(),
                task.title(), task.description(), task.role(), task.days(), task.after() + offset)));
    }

    // 쓸 수 없는 답이면 null. 모르는 요구사항 번호 · 빈 제목은 그 태스크만 버림.
    // 앞 작업은 이 답에서 앞에 남은 같은 요구사항 태스크만 인정 (위치는 이 답 안 기준)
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
        Map<String, Integer> positions = new HashMap<>();
        for (JsonNode item : json.path("tasks")) {
            Long requirementId = ids.get(item.path("requirement").asString("").strip());
            String title = item.path("title").asString("").strip();
            String role = item.path("role").asString("");
            if (requirementId == null || title.isEmpty() || !DevRoles.contains(role)) {
                continue;
            }
            String description = item.path("description").asString("").strip();
            int days = Math.clamp(item.path("days").asInt(1), 1, MAX_DAYS);
            Integer after = positions.get(item.path("after").asString("").strip());
            if (after != null && !generated.get(after).requirementId().equals(requirementId)) {
                after = null;
            }
            String key = item.path("key").asString("").strip();
            if (!key.isEmpty()) {
                positions.putIfAbsent(key, generated.size());
            }
            generated.add(new Generated(requirementId, title.length() > TITLE_LIMIT ? title.substring(0, TITLE_LIMIT)
                    : title, description.isEmpty() ? null : description, role, days, after));
        }
        return generated;
    }
}
