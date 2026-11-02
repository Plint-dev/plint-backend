package com.plint.domain.document.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

import com.plint.infra.pdf.PdfLayout;

/**
 * 추출한 글을 편집기 JSON(ProseMirror · Tiptap 형식)으로 바꿈. 줄마다 문단 하나.
 * 표 · 2단처럼 확인이 필요한 문단에는 attrs.extractionCheck(번호)를 달고, 항목 목록은 doc.attrs.extractionChecks에 둠
 */
public final class EditorContent {

    private EditorContent() {
    }

    public static String fromPdf(PdfLayout.Result pdf, ObjectMapper objectMapper) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (PdfLayout.Block block : pdf.blocks()) {
            addParagraph(block.text(), block.check(), blocks);
        }
        List<Map<String, Object>> checks = new ArrayList<>();
        for (PdfLayout.Check check : pdf.checks()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", check.index());
            item.put("kind", check.kind().name());
            item.put("originalPage", check.originalPage());
            item.put("status", ExtractionChecks.Status.PENDING.name());
            checks.add(item);
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", "doc");
        if (!checks.isEmpty()) {
            doc.put("attrs", Map.of(ExtractionChecks.DOC_ATTR, checks));
        }
        doc.put("content", blocks);
        return objectMapper.writeValueAsString(doc);
    }

    public static String fromText(String text, ObjectMapper objectMapper) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (String line : text.split("\\R")) {
            addParagraph(line, null, blocks);
        }
        return objectMapper.writeValueAsString(Map.of("type", "doc", "content", blocks));
    }

    private static void addParagraph(String text, Integer check, List<Map<String, Object>> blocks) {
        // NUL 문자는 PostgreSQL jsonb에 저장할 수 없어 뺌 (PDF에서 가끔 섞여 나옴)
        String trimmed = text.replace("\0", "").strip();
        if (trimmed.isEmpty()) {
            return;
        }
        Map<String, Object> paragraph = new LinkedHashMap<>();
        paragraph.put("type", "paragraph");
        if (check != null) {
            paragraph.put("attrs", Map.of(ExtractionChecks.BLOCK_ATTR, check));
        }
        paragraph.put("content", List.of(Map.of("type", "text", "text", trimmed)));
        blocks.add(paragraph);
    }
}
