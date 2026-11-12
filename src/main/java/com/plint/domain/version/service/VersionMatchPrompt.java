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
            입력은 옛 요구사항 문장과 새 요구사항 문장의 짝 여러 개다. 짝마다 새 문장이 옛 요구사항을 고친 것인지 판단한다.

            choice
            - SAME_EDITED: 같은 기능 · 같은 규칙을 고쳐 쓴 것이다. 다루는 대상과 목적이 같으면 아래는 모두 여기다
              - 숫자 · 조건 · 표현이 바뀜 (예: "주문 취소는 결제 후 1시간까지" → "주문 취소는 배송 전까지")
              - 문장 일부(절 · 조건 · 예외 · 덧붙인 설명)를 지움
                (예: "원장 첫 사용 안내 화면은 두지 않고, 파일럿은 운영자가 직접 안내한다." → "원장 첫 사용 안내 화면은 두지 않는다.")
              - 문장에 절 · 조건 · 예외를 덧붙임 (예: "가입은 이메일로 한다" → "가입은 이메일로 하고, 14세 미만은 보호자 동의를 받는다")
              - 허용 ↔ 금지처럼 같은 규칙의 결론만 뒤집힘
            - NEW: 다른 기능 · 다른 규칙이다. 같은 화면 · 같은 주제를 다루지만 정하는 내용이 다르거나,
              옛 요구사항을 지우고 다른 요구사항을 새로 넣은 것이다
              (예: "주문 취소는 배송 전까지" → "주문 취소 시 쿠폰은 돌려준다")

            판단 순서
            1. 새 문장이 옛 문장의 주어 · 대상 · 핵심 서술을 그대로 담고 있으면 SAME_EDITED다. 지워지거나 덧붙은 부분이 있다는 이유만으로 NEW로 고르지 않는다.
            2. 그렇지 않으면 두 문장이 정하는 대상(무엇에 대한 규칙인가)이 같은지 본다. 같으면 SAME_EDITED, 다르면 NEW다.

            confidence: 판단을 얼마나 확신하는지 0 ~ 1. 0.7 미만인 짝만 사람이 직접 확인한다.
            - 0.9 이상: 위 기준으로 분명하다
            - 0.7 ~ 0.9: 대체로 맞지만 다르게 볼 여지가 조금 있다
            - 0.7 미만: 두 쪽 모두 그럴듯해 정말 고를 수 없을 때만 준다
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
