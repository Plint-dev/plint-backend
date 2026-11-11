package com.plint.domain.version.service;

import java.util.List;
import java.util.Map;

/**
 * 새 버전 매칭: 유사도가 애매한(0.6 ~ 0.9) 옛 문장 ↔ 새 문장 짝이 같은 요구사항을 고친 것인지, 새로 생긴 요구사항인지 묻는 지시문 · 답 모양
 */
final class VersionMatchPrompt {

    private VersionMatchPrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 기획서의 옛 버전과 새 버전을 비교하는 검토자다.
            입력은 옛 요구사항 문장과 새 요구사항 문장의 짝 여러 개다. 짝마다 둘이 같은 요구사항인지 판단한다.

            choice
            - SAME_EDITED: 같은 기능 · 같은 규칙을 고쳐 쓴 것이다. 숫자 · 조건 · 표현이 바뀌어도 다루는 대상과 목적이 같으면 여기다
              (예: "주문 취소는 결제 후 1시간까지" → "주문 취소는 배송 전까지")
            - NEW: 다른 기능 · 다른 규칙이다. 주제만 비슷하거나, 옛 요구사항을 지우고 다른 요구사항을 새로 넣은 것이다

            confidence: 판단을 얼마나 확신하는지 0 ~ 1. 애매하면 0.7 아래로 준다. 사람이 이 값이 낮은 짝만 직접 확인한다.
            pair: 입력의 짝 번호. 모든 짝에 대해 하나씩 답한다.
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("matches"),
            "properties", Map.of(
                    "matches", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("pair", "choice", "confidence"),
                                    "properties", Map.of(
                                            "pair", Map.of("type", "integer"),
                                            "choice", Map.of("type", "string", "enum", List.of("SAME_EDITED", "NEW")),
                                            "confidence", Map.of("type", "number"))))));

    record Pair(String section, String oldText, String newText) {
    }

    /**
     * @param pairs 짝 번호는 1부터 이 순서대로
     */
    static String user(List<Pair> pairs) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < pairs.size(); i++) {
            Pair pair = pairs.get(i);
            text.append("[짝 ").append(i + 1).append("]\n");
            if (pair.section() != null) {
                text.append("섹션: ").append(pair.section()).append('\n');
            }
            text.append("옛 문장: ").append(pair.oldText()).append('\n');
            text.append("새 문장: ").append(pair.newText()).append("\n\n");
        }
        return text.toString();
    }
}
