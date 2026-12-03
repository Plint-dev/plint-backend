package com.plint.domain.issue.service;

import java.util.List;
import java.util.Map;

/**
 * ② 이슈를 처음 열 때: 관리자가 결정할 때 참고할 관점별 입장과 선택지 2~3개를 받는 지시문 · 답 모양.
 * 어느 쪽을 고르라고 추천하지 않음 (결정은 사람이)
 */
final class IssueOptionsPrompt {

    private IssueOptionsPrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 기획 팀이 기획서의 쟁점(이슈)을 결정할 때 참고할 선택지를 정리해 주는 도우미다.
            입력은 이슈 하나다. 제목, 쟁점 요약 또는 설명, 걸린 요구사항 문장, 원문에서 고른 문장과 제안 문장,
            같은 요구사항에 대해 팀이 예전에 내린 결정과 그 이유가 있을 수 있다.
            입력에 없는 사실(현재 구현 상태, 코드, 수치, 사용자 통계 등)은 지어내거나 추측하지 않는다.

            perspectives: 4개 관점을 모두 하나씩 쓴다. 관련이 적어 보이는 관점도 빼지 않고,
            그 관점에서 이 쟁점을 볼 때 확인할 점을 찾아 쓴다.
            - view: UX(사용자 경험) / DEV(개발 · 운영) / SECURITY(보안 · 개인정보) / PLANNING(사업 · 일정 · 범위), 4개 모두 한 번씩
            - position: 그 관점에서 무엇을 중요하게 보는지 한 문장
            - risk: 그 관점이 가장 걱정하는 위험을 짧은 명사구로 (예: "가입 완료율 하락")

            options: 팀이 고를 수 있는 서로 다른 길. 기본은 2개다.
            - 바꾸자고 제안한 문장이 있으면 A는 "제안대로 바꾸기", B는 "지금 문장 유지"로 한다
            - 3번째는 앞의 두 개와 전혀 다른 길(예: 조건을 나눠 둘 다 살리기)이 분명할 때만 쓴다. 애매하면 2개로 끝낸다
            - title: 무엇을 어떻게 하자는 것인지 30자 안의 한 줄. 원문의 숫자 · 조건 표현을 그대로 쓰고
              "단축" · "연장" · "강화"처럼 방향을 해석한 말로 바꾸지 않는다 (예: "픽업 30분 전까지 무료 취소", "2단계 인증은 결제할 때만")
            - pros: 좋아지는 점 1~3개, cons: 감수할 점 1~3개. 각각 한 문장, 그 선택지에서 실제로 생기는 결과만
              (예: 취소 가능 시각이 픽업에 가까워지면 고객은 더 늦게까지 취소할 수 있고, 매장은 더 늦게 수량을 확정한다)
            - 입력에 예전 결정이 있을 때만, 그 이유와 어긋나는 선택지의 cons에 적는다. 없으면 예전 결정 이야기를 쓰지 않는다
            - 어느 선택지가 낫다고 추천하거나 순위를 매기지 않는다. 결정은 팀이 한다

            문장은 모두 한국어 존댓말 "~요"체로 짧게 쓴다 (예: "가입 이탈이 늘 수 있어요").
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("perspectives", "options"),
            "properties", Map.of(
                    "perspectives", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("view", "position", "risk"),
                                    "properties", Map.of(
                                            "view", Map.of("type", "string", "enum",
                                                    List.of("UX", "DEV", "SECURITY", "PLANNING")),
                                            "position", Map.of("type", "string"),
                                            "risk", Map.of("type", "string")))),
                    "options", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("title", "pros", "cons"),
                                    "properties", Map.of(
                                            "title", Map.of("type", "string"),
                                            "pros", Map.of("type", "array", "items", Map.of("type", "string")),
                                            "cons", Map.of("type", "array", "items", Map.of("type", "string")))))));

    record Input(String label, String title, String issueType, String detectType, String summary, String description,
                 List<String> requirements, String quote, String proposed, List<String> pastDecisions) {
    }

    static String user(Input input) {
        StringBuilder text = new StringBuilder();
        text.append("이슈: ").append(input.label()).append(' ').append(input.title()).append('\n');
        text.append("이슈 타입: ").append(input.issueType());
        if (input.detectType() != null) {
            text.append(" / 찾은 문제: ").append(input.detectType());
        }
        text.append('\n');
        line(text, "쟁점 요약", input.summary());
        line(text, "설명", input.description());
        if (!input.requirements().isEmpty()) {
            text.append("걸린 요구사항:\n");
            input.requirements().forEach(requirement -> text.append("- ").append(requirement).append('\n'));
        }
        line(text, "원문에서 고른 문장", input.quote());
        line(text, "바꾸자고 제안한 문장", input.proposed());
        if (!input.pastDecisions().isEmpty()) {
            text.append("같은 요구사항에 대한 예전 결정:\n");
            input.pastDecisions().forEach(decision -> text.append("- ").append(decision).append('\n'));
        }
        return text.toString();
    }

    private static void line(StringBuilder text, String name, String value) {
        if (value != null && !value.isBlank()) {
            text.append(name).append(": ").append(value.strip()).append('\n');
        }
    }
}
