package com.plint.domain.task.service;

import java.util.List;
import java.util.Map;

/**
 * ③ 결정 · 요청 뒤: 요구사항마다 개발 태스크와 예상 일수를 받는 지시문 · 답 모양.
 * 담당자 · 날짜는 코드 규칙(TaskPlacement)으로 정하므로 AI에게 묻지 않음
 */
final class TaskGeneratePrompt {

    private TaskGeneratePrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 개발 팀이 기획서 요구사항을 개발 태스크로 나누는 것을 돕는 도우미다.
            입력은 요구사항 목록(번호, 분야, 우선순위, 문장)과 팀에 있는 직무 목록이다.

            tasks: 요구사항마다 실제로 해야 할 개발 작업을 1~4개로 나눈다.
            - requirement: 그 태스크가 나온 요구사항 번호를 입력 그대로 (예: "R-03")
            - title: 무엇을 만드는지 30자 안의 한 줄 (예: "가입 폼 UI", "가입 API", "가입 흐름 QA")
            - description: 완료 조건을 한두 문장으로. 요구사항 문장의 숫자 · 조건을 그대로 쓴다
            - role: 그 작업을 맡을 개발 직무. FRONTEND(화면 · 클라이언트) / BACKEND(서버 · API · 데이터) 중 하나만 고른다.
              기획 · 디자인 · QA는 태스크로 만들지 않는다. 팀 직무 목록에 있는 직무를 먼저 고른다
            - days: 한 사람이 끝내는 데 드는 예상 작업일 수 (1~10의 정수)
            요구사항에 없는 기능을 지어내지 않는다. 같은 작업을 두 요구사항에 중복해서 만들지 않는다.
            문장은 모두 한국어로 짧게 쓴다.
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("tasks"),
            "properties", Map.of(
                    "tasks", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("requirement", "title", "description", "role", "days"),
                                    "properties", Map.of(
                                            "requirement", Map.of("type", "string"),
                                            "title", Map.of("type", "string"),
                                            "description", Map.of("type", "string"),
                                            "role", Map.of("type", "string", "enum",
                                                    DevRoles.ALL),
                                            "days", Map.of("type", "integer"))))));

    record Requirement(String label, List<String> fields, String priority, String text) {
    }

    static String user(List<Requirement> requirements, List<String> roles) {
        StringBuilder text = new StringBuilder();
        text.append("팀 개발 직무: ").append(roles.isEmpty() ? "(없음)" : String.join(", ", roles)).append("\n\n요구사항:\n");
        for (Requirement requirement : requirements) {
            text.append(requirement.label());
            if (requirement.fields() != null && !requirement.fields().isEmpty()) {
                text.append(" [").append(String.join(", ", requirement.fields())).append(']');
            }
            text.append(" (우선순위 ").append(requirement.priority() == null ? "미정" : requirement.priority()).append(") ")
                    .append(requirement.text()).append('\n');
        }
        return text.toString();
    }
}
