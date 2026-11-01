package com.plint.domain.document.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

/**
 * 추출한 글을 편집기 JSON(ProseMirror · Tiptap 형식)으로 바꿈.
 * 지금은 줄마다 문단 하나. 제목 · 섹션 구분은 섹션 나누기(#17)에서
 */
public final class EditorContent {

    private EditorContent() {
    }

    public static String fromPages(List<String> pages, ObjectMapper objectMapper) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (String page : pages) {
            addLines(page, blocks);
        }
        return objectMapper.writeValueAsString(Map.of("type", "doc", "content", blocks));
    }

    public static String fromText(String text, ObjectMapper objectMapper) {
        return fromPages(List.of(text), objectMapper);
    }

    private static void addLines(String text, List<Map<String, Object>> blocks) {
        for (String line : text.split("\\R")) {
            // NUL 문자는 PostgreSQL jsonb에 저장할 수 없어 뺌 (PDF에서 가끔 섞여 나옴)
            String trimmed = line.replace("\0", "").strip();
            if (!trimmed.isEmpty()) {
                blocks.add(Map.of("type", "paragraph",
                        "content", List.of(Map.of("type", "text", "text", trimmed))));
            }
        }
    }
}
