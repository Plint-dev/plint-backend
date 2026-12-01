package com.plint.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import com.plint.domain.task.service.TaskGeneratePrompt.Requirement;
import com.plint.domain.task.service.TaskGenerator.Generated;
import com.plint.infra.ai.ClaudeClient;

class TaskGeneratorTest {

    private final ClaudeClient claudeClient = mock(ClaudeClient.class);
    private final TaskGenerator generator = new TaskGenerator(claudeClient, JsonMapper.builder().build());

    @Test
    void 앞_작업은_같은_요구사항의_앞_태스크만_인정하고_일수는_3일까지() {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("""
                {"tasks": [
                  {"key": "R-01-1", "requirement": "R-01", "title": "가입 API", "description": "", "role": "BACKEND", "days": 5, "after": ""},
                  {"key": "R-01-2", "requirement": "R-01", "title": "가입 API 연동", "description": "", "role": "FRONTEND", "days": 1, "after": "R-01-1"},
                  {"key": "R-02-1", "requirement": "R-02", "title": "결제 화면", "description": "", "role": "FRONTEND", "days": 2, "after": "R-01-1"},
                  {"key": "R-02-2", "requirement": "R-02", "title": "결제 API", "description": "", "role": "BACKEND", "days": 1, "after": "R-02-9"}
                ]}""");

        List<Generated> tasks = generator.generate(List.of(requirement("R-01"), requirement("R-02")),
                Map.of("R-01", 1L, "R-02", 2L), List.of("FRONTEND", "BACKEND"));

        assertThat(tasks).extracting(Generated::days).containsExactly(3, 1, 2, 1);
        assertThat(tasks).extracting(Generated::after).containsExactly(null, 0, null, null);
    }

    @Test
    void 태스크가_없는_요구사항만_한_번_더_묻고_앞_작업_위치를_이어_붙인다() {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("""
                {"tasks": [
                  {"key": "R-01-1", "requirement": "R-01", "title": "가입 API", "description": "", "role": "BACKEND", "days": 1, "after": ""}
                ]}""", """
                {"tasks": [
                  {"key": "x", "requirement": "R-01", "title": "중복 태스크", "description": "", "role": "BACKEND", "days": 1, "after": ""},
                  {"key": "R-02-1", "requirement": "R-02", "title": "통계 API", "description": "", "role": "BACKEND", "days": 2, "after": ""},
                  {"key": "R-02-2", "requirement": "R-02", "title": "통계 연동", "description": "", "role": "FRONTEND", "days": 1, "after": "R-02-1"}
                ]}""");

        List<Generated> tasks = generator.generate(List.of(requirement("R-01"), requirement("R-02")),
                Map.of("R-01", 1L, "R-02", 2L), List.of("FRONTEND", "BACKEND"));

        assertThat(tasks).extracting(Generated::title).containsExactly("가입 API", "통계 API", "통계 연동");
        assertThat(tasks).extracting(Generated::after).containsExactly(null, null, 1);
        verify(claudeClient, times(2)).askJson(anyString(), anyString(), anyMap(), anyLong());
    }

    @Test
    void 다시_물어도_태스크가_없으면_만든_태스크만_돌려준다() {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("""
                {"tasks": [
                  {"key": "R-01-1", "requirement": "R-01", "title": "가입 API", "description": "", "role": "BACKEND", "days": 1, "after": ""}
                ]}""", "{\"tasks\": []}");

        List<Generated> tasks = generator.generate(List.of(requirement("R-01"), requirement("R-02")),
                Map.of("R-01", 1L, "R-02", 2L), List.of("FRONTEND", "BACKEND"));

        assertThat(tasks).extracting(Generated::title).containsExactly("가입 API");
        verify(claudeClient, times(2)).askJson(anyString(), anyString(), anyMap(), anyLong());
    }

    @Test
    void 요구사항을_나눠_물으면_앞_작업_위치를_전체_목록_기준으로_바꾼다() {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("""
                {"tasks": [
                  {"key": "a", "requirement": "R-01", "title": "API", "description": "", "role": "BACKEND", "days": 1, "after": ""},
                  {"key": "b", "requirement": "R-01", "title": "연동", "description": "", "role": "FRONTEND", "days": 1, "after": "a"}
                ]}""");
        List<Requirement> requirements = new ArrayList<>();
        Map<String, Long> ids = new LinkedHashMap<>();
        for (int i = 0; i <= TaskGenerator.CHUNK; i++) {
            requirements.add(requirement("R-01"));
        }
        ids.put("R-01", 1L);

        List<Generated> tasks = generator.generate(requirements, ids, List.of("FRONTEND", "BACKEND"));

        verify(claudeClient, times(2)).askJson(anyString(), anyString(), anyMap(), anyLong());
        assertThat(tasks).extracting(Generated::after).containsExactly(null, 0, null, 2);
    }

    private static Requirement requirement(String label) {
        return new Requirement(label, List.of(), "HIGH", "요구사항");
    }
}
