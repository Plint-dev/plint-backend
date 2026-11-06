package com.plint.domain.teamrule.service;

import java.util.List;
import java.util.Map;

import com.plint.domain.teamrule.repository.RuleCheckRepository.Candidate;

/**
 * 규칙 재검사: 팀 규칙 하나와 가까운 요구사항 여러 개를 보내 요구사항마다 위반 여부 · 확신 · 심각도 · 근거를 받는 지시문 · 답 모양
 */
final class RuleJudgePrompt {

    private RuleJudgePrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 기획서의 요구사항이 팀이 정한 규칙(팀 규칙 또는 법 · 규제)을 어기는지 판정하는 검토자다.
            입력은 규칙 한 문장과, 그 규칙과 내용이 가까운 요구사항 여러 개다. 요구사항마다 번호가 있다.

            violates: 요구사항을 그대로 만들면 규칙을 어기게 되면 true.
            false로 판정할 것
            - 규칙과 주제만 비슷하고 실제로 어기지 않는다
            - 요구사항이 규칙을 지키는 방향이거나, 규칙이 다루지 않는 상황 · 대상이다
            - 어기는지 판단할 정보가 부족하다. 확신이 없으면 false다
            confidence: 위반 판정의 확신 (0 ~ 1). 원문만으로 분명하면 0.8 이상, 해석에 따라 갈리면 0.5 안팎.
            severity (위반이 아니면 NONE)
            - HIGH: 법 · 규제 위반, 돈 · 권한 · 개인정보 문제
            - MEDIUM: 팀 규칙을 어겨 기능 동작이 달라진다
            - LOW: 문구 · 표시 정도
            title: 위반이면 이슈 제목. "요구사항 요약 ↔ 규칙 요약"으로 40자 안에 쓴다
              (예: "가입 시 마케팅 동의 일괄 ↔ 동의 분리"). 위반이 아니면 빈 문자열.
            reason: 위반이면 요구사항의 어느 부분이 규칙의 어느 부분을 왜 어기는지 한두 문장으로 쓴다. 아니면 빈 문자열.
            requirement: 입력의 요구사항 번호. 모든 요구사항에 대해 하나씩 답한다.
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("judgments"),
            "properties", Map.of(
                    "judgments", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("requirement", "violates", "confidence", "severity", "title",
                                            "reason"),
                                    "properties", Map.of(
                                            "requirement", Map.of("type", "integer"),
                                            "violates", Map.of("type", "boolean"),
                                            "confidence", Map.of("type", "number"),
                                            "severity", Map.of("type", "string", "enum",
                                                    List.of("HIGH", "MEDIUM", "LOW", "NONE")),
                                            "title", Map.of("type", "string"),
                                            "reason", Map.of("type", "string"))))));

    /**
     * @param category TEAM / LEGAL
     */
    static String user(String rule, String category, List<Candidate> candidates) {
        StringBuilder text = new StringBuilder();
        text.append("[규칙] (").append("LEGAL".equals(category) ? "법 · 규제" : "팀 규칙").append(") ")
                .append(rule).append("\n\n");
        for (int i = 0; i < candidates.size(); i++) {
            Candidate candidate = candidates.get(i);
            text.append("[요구사항 ").append(i + 1).append("] (섹션: ")
                    .append(candidate.sectionTitle() == null ? "-" : candidate.sectionTitle())
                    .append(", 우선순위: ").append(candidate.priority() == null ? "-" : candidate.priority())
                    .append(") ").append(candidate.text()).append('\n');
        }
        return text.toString();
    }
}
