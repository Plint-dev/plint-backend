package com.plint.domain.task.service;

import java.util.List;
import java.util.Map;

/**
 * ③ 결정 · 요청 뒤: 요구사항마다 WBS처럼 1~3일 크기로 나눈 개발 태스크 · 예상 일수 · 앞 작업을 받는 지시문 · 답 모양.
 * 담당자 · 날짜는 코드 규칙(TaskPlacement)으로 정하므로 AI에게 묻지 않음
 */
final class TaskGeneratePrompt {

    private TaskGeneratePrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 개발 팀이 기획서 요구사항을 WBS처럼 작업 단위(work package)로 잘게 나누는 것을 돕는 도우미다.
            입력은 요구사항 목록(번호, 분야, 우선순위, 문장)과 팀에 있는 직무 목록이다.

            tasks: 요구사항마다 실제로 해야 할 개발 작업을 한 사람이 1~3일 안에 끝낼 수 있는 크기로 나눈다 (보통 2~8개).
            나누는 기준:
            - 산출물 하나가 태스크 하나다. 3일이 넘을 것 같으면 더 나눈다
            - BACKEND는 데이터(테이블 · 저장), API(기능 단위로 하나씩), 규칙 · 외부 연동(메일 · 알림 · 결제 등)으로 나눈다
            - FRONTEND는 화면 UI(화면 · 큰 영역 단위), 입력 검사 · 상태 처리, API 연동으로 나눈다
            - 요구사항이 아주 작으면 1개도 된다. 억지로 쪼개지 않는다
            필드:
            - key: 이 답 안에서만 쓰는 태스크 이름표 (예: "R-03-1", "R-03-2")
            - requirement: 그 태스크가 나온 요구사항 번호를 입력 그대로 (예: "R-03")
            - title: 무엇을 만드는지 30자 안의 한 줄 (예: "가입 폼 UI", "가입 API", "인증 메일 발송")
            - description: 완료 조건을 한두 문장으로. 요구사항 문장의 숫자 · 조건을 그대로 쓴다
            - role: 그 작업을 맡을 개발 직무. FRONTEND(화면 · 클라이언트) / BACKEND(서버 · API · 데이터) 중 하나만 고른다.
              기획 · 디자인 · QA는 태스크로 만들지 않는다. 팀 직무 목록에 있는 직무를 먼저 고른다
            - days: 한 사람이 끝내는 데 드는 예상 작업일 수 (1~3의 정수)
            - after: 이 태스크를 시작하려면 먼저 끝나야 하는 같은 요구사항 태스크의 key (예: API 연동 → 그 API). 없으면 빈 문자열.
              앞에 적은 태스크만 가리킨다
            요구사항 순서대로, 한 요구사항 안에서는 먼저 할 작업부터 적는다.
            입력의 모든 요구사항에 태스크를 하나 이상 만든다. 마지막 요구사항까지 빠뜨리지 않았는지 확인하고 끝낸다.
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
                                    "required", List.of("key", "requirement", "title", "description", "role", "days",
                                            "after"),
                                    "properties", Map.of(
                                            "key", Map.of("type", "string"),
                                            "requirement", Map.of("type", "string"),
                                            "title", Map.of("type", "string"),
                                            "description", Map.of("type", "string"),
                                            "role", Map.of("type", "string", "enum",
                                                    DevRoles.ALL),
                                            "days", Map.of("type", "integer"),
                                            "after", Map.of("type", "string"))))));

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
