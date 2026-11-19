package com.plint.domain.document.service;

import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 원문(편집기 JSON) 안의 추출 확인 항목. 목록은 doc.attrs.extractionChecks, 위치는 attrs.extractionCheck가 달린 문단.
 * 목록은 서버가 지키고 (원문을 고쳐 보내도 앞선 목록을 이어 씀), 문단 표시는 편집기가 지킴
 */
public final class ExtractionChecks {

    public static final String DOC_ATTR = "extractionChecks";
    public static final String BLOCK_ATTR = "extractionCheck";
    // 붙여넣은 글의 표 항목: 합치기 전 원래 줄들
    public static final String ORIGINAL = "original";

    private ExtractionChecks() {
    }

    public enum Status {
        PENDING, // 확인 전
        CONFIRMED, // 확인 완료
        EDITED, // 수정 완료
        EXCLUDED // 분석에서 뺌 (원문에는 남고, 문장 표 · 요구사항 추출 · AI 판정에서 빠짐)
    }

    public enum Action {
        CONFIRM(Status.CONFIRMED),
        EDIT(Status.EDITED),
        REOPEN(Status.PENDING), // 다시 고치기
        EXCLUDE(Status.EXCLUDED), // 분석에서 빼기
        INCLUDE(Status.PENDING); // 분석에 다시 넣기 (확인 전으로)

        private final Status to;

        Action(Status to) {
            this.to = to;
        }
    }

    public record Change(Integer index, Action action) {
    }

    /**
     * 확인 전 항목 수
     */
    public static int pending(String content, ObjectMapper objectMapper) {
        int count = 0;
        for (JsonNode check : objectMapper.readTree(content).path("attrs").path(DOC_ATTR)) {
            if (Status.PENDING.name().equals(check.path("status").asString(""))) {
                count++;
            }
        }
        return count;
    }

    /**
     * 확인 전인 표(TABLE) 항목 수. 표는 합친 글이 맞는지 사람이 봐야 해서 force로도 넘길 수 없음
     */
    public static int pendingTables(String content, ObjectMapper objectMapper) {
        int count = 0;
        for (JsonNode check : objectMapper.readTree(content).path("attrs").path(DOC_ATTR)) {
            if ("TABLE".equals(check.path("kind").asString(""))
                    && Status.PENDING.name().equals(check.path("status").asString(""))) {
                count++;
            }
        }
        return count;
    }

    /**
     * 고친 원문(없으면 저장된 원문)에 저장된 목록을 옮기고 항목 처리를 반영한 새 원문
     *
     * @param edited 고친 편집기 JSON (없으면 null)
     */
    public static String apply(String stored, JsonNode edited, List<Change> changes, ObjectMapper objectMapper) {
        ObjectNode storedDoc = (ObjectNode) objectMapper.readTree(stored);
        ObjectNode doc = edited == null ? storedDoc : validated(edited).deepCopy();

        JsonNode storedChecks = storedDoc.path("attrs").path(DOC_ATTR);
        ArrayNode checks = storedChecks.isArray() ? ((ArrayNode) storedChecks).deepCopy() : objectMapper.createArrayNode();
        for (Change change : changes) {
            if (change == null || change.index() == null || change.action() == null) {
                throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "확인 항목 번호와 처리를 보내 주세요.");
            }
            ObjectNode check = find(checks, change.index());
            check.put("status", change.action().to.name());
        }

        if (checks.isEmpty()) {
            if (doc.path("attrs").isObject()) {
                ((ObjectNode) doc.path("attrs")).remove(DOC_ATTR);
            }
        } else {
            JsonNode attrs = doc.path("attrs");
            ObjectNode docAttrs = attrs.isObject() ? (ObjectNode) attrs : doc.putObject("attrs");
            docAttrs.set(DOC_ATTR, checks);
        }
        stripNul(doc);
        return objectMapper.writeValueAsString(doc);
    }

    // NUL 문자는 PostgreSQL jsonb에 저장할 수 없어 글 값 안에서만 뺌 (역슬래시 · u0000이라고 적힌 글자는 그대로)
    private static void stripNul(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (var property : object.properties()) {
                JsonNode value = property.getValue();
                if (value.isString() && value.asString().indexOf('\0') >= 0) {
                    object.put(property.getKey(), value.asString().replace("\0", ""));
                } else {
                    stripNul(value);
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                JsonNode value = array.get(i);
                if (value.isString() && value.asString().indexOf('\0') >= 0) {
                    array.set(i, value.asString().replace("\0", ""));
                } else {
                    stripNul(value);
                }
            }
        }
    }

    private static ObjectNode find(ArrayNode checks, int index) {
        for (JsonNode check : checks) {
            if (check.path("index").asInt(-1) == index) {
                return (ObjectNode) check;
            }
        }
        throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "없는 확인 항목입니다: " + index);
    }

    private static ObjectNode validated(JsonNode content) {
        if (!content.isObject() || !"doc".equals(content.path("type").asString("")) || !content.path("content").isArray()) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "원문은 편집기 JSON({type: doc, content: [...]})으로 보내 주세요.");
        }
        return (ObjectNode) content;
    }
}
