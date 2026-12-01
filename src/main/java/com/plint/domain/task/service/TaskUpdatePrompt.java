package com.plint.domain.task.service;

import java.util.List;
import java.util.Map;

import com.plint.domain.task.repository.TaskUpdateRepository.ChangedRequirement;
import com.plint.domain.task.repository.TaskUpdateRepository.TaskInfo;

/**
 * 요구사항 문장이 바뀌었을 때 그 요구사항에 걸린 태스크를 어떻게 고칠지(갱신안) 받는 지시문 · 답 모양.
 * 빠진 요구사항의 태스크 삭제는 AI 없이 코드가 정함
 */
final class TaskUpdatePrompt {

    private TaskUpdatePrompt() {
    }

    static final String SYSTEM = """
            너는 기획서 요구사항이 바뀌었을 때 개발 태스크를 어떻게 고칠지 제안하는 도우미다.
            입력은 바뀐 요구사항마다 바뀌기 전 문장, 바뀐 뒤 문장, 그 요구사항에 걸린 지금 태스크 목록(번호, 제목, 내용, 상태, 직무)이다.
            바뀌기 전 문장이 없으면 새로 생긴 요구사항이다.

            items: 바뀐 내용 때문에 실제로 필요한 변경만 적는다. 바뀐 내용과 상관없는 태스크는 건드리지 않는다.
            - requirement: 요구사항 번호를 입력 그대로 (예: "R-03")
            - action: ADD(새 태스크) / MODIFY(지금 태스크의 제목 · 내용 고치기) / DELETE(더는 필요 없는 태스크)
            - task: MODIFY · DELETE면 입력에 있는 태스크 번호 그대로 (예: "T-08"), ADD면 빈 문자열
            - title: ADD · MODIFY면 바뀐 뒤 제목 30자 안의 한 줄, DELETE면 빈 문자열
            - description: ADD · MODIFY면 바뀐 뒤 완료 조건 한두 문장 (요구사항의 숫자 · 조건 그대로), DELETE면 빈 문자열
            - role: ADD면 맡을 개발 직무 FRONTEND(화면 · 클라이언트) / BACKEND(서버 · API · 데이터) 중 하나, 아니면 지금 태스크의 직무
              (지금 태스크의 직무가 둘 다 아니면 더 가까운 쪽). 기획 · 디자인 · QA 작업은 ADD하지 않는다
            - days: ADD면 한 사람이 끝내는 예상 작업일 수(1~3), 아니면 0
            ADD는 WBS처럼 한 사람이 1~3일 안에 끝낼 작업 단위로 나눈다. 3일이 넘을 것 같으면 여러 ADD로 나눈다
            (BACKEND는 데이터 · API · 규칙 · 외부 연동, FRONTEND는 화면 UI · 입력 검사 · 상태 처리 · API 연동 단위).
            - reason: 왜 바꾸는지 한 문장
            완료(DONE)된 태스크도 바뀐 내용 때문에 다시 해야 하면 MODIFY로 적는다.
            요구사항에 없는 기능을 지어내지 않는다. 문장은 모두 한국어로 짧게 쓴다.
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("items"),
            "properties", Map.of(
                    "items", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("requirement", "action", "task", "title", "description",
                                            "role", "days", "reason"),
                                    "properties", Map.ofEntries(
                                            Map.entry("requirement", Map.of("type", "string")),
                                            Map.entry("action", Map.of("type", "string", "enum",
                                                    List.of("ADD", "MODIFY", "DELETE"))),
                                            Map.entry("task", Map.of("type", "string")),
                                            Map.entry("title", Map.of("type", "string")),
                                            Map.entry("description", Map.of("type", "string")),
                                            Map.entry("role", Map.of("type", "string", "enum",
                                                    DevRoles.ALL)),
                                            Map.entry("days", Map.of("type", "integer")),
                                            Map.entry("reason", Map.of("type", "string")))))));

    static String user(List<ChangedRequirement> requirements, List<TaskInfo> tasks, List<String> roles) {
        StringBuilder text = new StringBuilder();
        text.append("팀 개발 직무: ").append(roles.isEmpty() ? "(없음)" : String.join(", ", roles)).append('\n');
        for (ChangedRequirement requirement : requirements) {
            text.append("\n요구사항 R-%02d\n".formatted(requirement.reqNo()));
            text.append("바뀌기 전: ").append(requirement.before() == null ? "(새 요구사항)" : requirement.before()).append('\n');
            text.append("바뀐 뒤: ").append(requirement.after()).append('\n');
            text.append("태스크:\n");
            List<TaskInfo> linked = tasks.stream()
                    .filter(task -> task.requirementId().equals(requirement.requirementId()))
                    .toList();
            if (linked.isEmpty()) {
                text.append("- (없음)\n");
            }
            for (TaskInfo task : linked) {
                text.append("- ").append(task.label()).append(" [").append(task.status()).append(", ")
                        .append(task.role() == null ? "직무 없음" : task.role()).append("] ").append(task.title());
                if (task.description() != null) {
                    text.append(" — ").append(task.description());
                }
                text.append('\n');
            }
        }
        return text.toString();
    }
}
