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
        return document(blocks, checks, objectMapper);
    }

    /**
     * 표가 풀린 것으로 보이는 구간은 한 행에 한 문단으로 합치고 확인 항목(TABLE)으로 둠. 합치기 전 줄은 항목의 original에
     */
    public static Content fromText(String text, ObjectMapper objectMapper) {
        PastedTable.Result pasted = PastedTable.detect(text);
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (PastedTable.Line line : pasted.lines()) {
            addParagraph(line.text(), line.table() == null ? null : line.table() + 1, blocks);
        }
        List<Map<String, Object>> checks = new ArrayList<>();
        for (int i = 0; i < pasted.tables().size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", i + 1);
            item.put("kind", PdfLayout.Kind.TABLE.name());
            item.put("status", ExtractionChecks.Status.PENDING.name());
            item.put(ExtractionChecks.ORIGINAL, pasted.tables().get(i).original().replace("\0", ""));
            checks.add(item);
        }
        return new Content(document(blocks, checks, objectMapper), checks.size());
    }

    /**
     * @param checks 확인 항목 수
     */
    public record Content(String json, int checks) {
    }

    private static String document(List<Map<String, Object>> blocks, List<Map<String, Object>> checks,
                                   ObjectMapper objectMapper) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", "doc");
        if (!checks.isEmpty()) {
            doc.put("attrs", Map.of(ExtractionChecks.DOC_ATTR, checks));
        }
        doc.put("content", blocks);
        return objectMapper.writeValueAsString(doc);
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
