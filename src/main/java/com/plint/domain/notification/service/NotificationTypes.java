package com.plint.domain.notification.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * 알림 이벤트 25종: 누가 받는지(recipients) · 목록에 보일 제목 · 누르면 갈 화면(link).
 * 알림은 {@code notifications(type, payload)}로 저장하고, 제목 · 링크는 목록을 볼 때 payload로 만듦.
 * 링크에는 화면(screen)과 payload의 대상 id(teamId · projectId · issueId 등)를 담음
 */
public final class NotificationTypes {

    private NotificationTypes() {
    }

    /**
     * @param recipients 받는 사람 규칙
     * @param screen     누르면 갈 화면
     * @param ids        링크에 담을 payload 키
     * @param title      payload → 제목
     */
    public record Spec(String type, String recipients, String screen, List<String> ids,
                       Function<Map<String, Object>, String> title) {
    }

    private static final List<String> ISSUE = List.of("projectId", "issueId");
    private static final List<String> TASK = List.of("projectId", "taskId");

    public static final List<Spec> SPECS = List.of(
            new Spec("NEW_DOC_VERSION", "프로젝트 팀 멤버 (올린 사람 제외)", "DOCUMENT", List.of("projectId", "versionId"),
                    p -> "새 기획서 %s이 올라왔어요".formatted(text(p, "version"))),
            new Spec("VERSION_CHECK_NEEDED", "새 버전을 올린 사람", "VERSION_CHECK", List.of("projectId", "versionId"),
                    p -> "%s에서 확인할 요구사항이 %s개 있어요".formatted(text(p, "version"), text(p, "remaining"))),
            new Spec("RULE_RECHECK_DONE", "대표 관리자", "ISSUES", List.of("projectId", "ruleId"),
                    p -> "팀 규칙 재검사가 끝났어요 (새 이슈 %s개)".formatted(text(p, "newIssues"))),
            new Spec("RULE_CHANGED", "그 규칙 위반 이슈의 담당자", "TEAM_RULES", List.of("ruleId"),
                    p -> "담당 이슈의 팀 규칙이 %s".formatted(switch (text(p, "change")) {
                        case "DISABLED" -> "꺼졌어요";
                        case "DELETED" -> "삭제됐어요";
                        default -> "바뀌었어요";
                    })),
            new Spec("NEW_ISSUE", "프로젝트 기획 직무 멤버", "ISSUE", ISSUE,
                    p -> "새 이슈 %s %s".formatted(text(p, "label"), text(p, "title"))),
            new Spec("ISSUE_ASSIGNED", "이슈 담당자 (본인이 맡은 건 제외)", "ISSUE", ISSUE,
                    p -> "%s %s 이슈를 맡았어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("DEADLINE_SOON", "이슈 담당자", "ISSUE", ISSUE,
                    p -> "%s %s 결정 기한이 다가와요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("OPINION_REQUESTED", "의견을 요청받은 사람", "ISSUE", ISSUE,
                    p -> "%s %s에 의견 요청이 왔어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("OPINION_ANSWERED", "의견을 요청한 사람", "ISSUE", ISSUE,
                    p -> "%s %s에 의견이 도착했어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("DECISION_DONE", "이슈 담당자 · 의견을 낸 사람 (결정한 사람 제외)", "ISSUE", ISSUE,
                    p -> "%s %s 결정이 났어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("OPEN_ISSUE_DIGEST", "결정 대기 이슈를 맡은 사람", "ISSUES", List.of("projectId"),
                    p -> "결정을 기다리는 이슈가 %s개 있어요".formatted(text(p, "count"))),
            new Spec("ISSUE_MAYBE_RESOLVED", "이슈 담당자", "ISSUE", ISSUE,
                    p -> "%s %s 이슈가 새 버전에서 풀렸을 수 있어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("TASK_UPDATE_CREATED", "프로젝트 개발 직무(FRONTEND · BACKEND) 멤버", "TASK_UPDATE",
                    List.of("projectId", "batchId"), p -> "요구사항이 바뀌어 태스크 갱신안이 생겼어요"),
            new Spec("TASK_ASSIGNED", "태스크 담당자 (본인이 맡은 건 제외)", "TASK", TASK,
                    p -> "%s %s 태스크를 맡았어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("TASK_SCHEDULE_CHANGED", "태스크 담당자", "TASK", TASK,
                    p -> "%s %s 일정이 바뀌었어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("REQ_CHANGED_ON_TASK", "바뀌거나 취소된 태스크의 담당자 (갱신안을 적용한 사람 제외)", "TASK", TASK,
                    p -> "%s %s의 요구사항이 바뀌었어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("TASK_UNBLOCKED", "막혀 있던 태스크의 담당자", "TASK", TASK,
                    p -> "%s %s를 다시 진행할 수 있어요".formatted(text(p, "label"), text(p, "title"))),
            new Spec("FEEDBACK_SURGE", "프로젝트 기획 직무 멤버", "FEEDBACK", List.of("projectId"),
                    p -> "피드백이 갑자기 늘었어요"),
            new Spec("AUTO_COLLECT_FAILED", "대표 관리자", "FEEDBACK", List.of("projectId"),
                    p -> "앱스토어 리뷰 자동 수집에 실패했어요"),
            new Spec("INVITE_EXPIRED", "대표 관리자", "TEAM_MEMBERS", List.of("inviteId"),
                    p -> "%s 초대가 만료됐어요".formatted(text(p, "email").isEmpty() ? "보낸" : text(p, "email"))),
            new Spec("NEW_APPLICANT", "대표 관리자", "APPLICANT", List.of("postId", "applicationId"),
                    p -> "%s 님이 지원했어요".formatted(text(p, "name"))),
            new Spec("INTERVIEW_SELECTED", "대표 관리자", "APPLICANT", List.of("postId", "applicationId"),
                    p -> "%s 님이 면접 시간을 골랐어요".formatted(text(p, "name"))),
            new Spec("APPLICATION_STAGE", "지원자 (팀 밖)", "MY_APPLICATION", List.of("applicationId"),
                    p -> "%s 지원 상태가 바뀌었어요".formatted(text(p, "teamName"))),
            new Spec("ADMIN_CHANGED", "권한이 바뀐 멤버", "TEAM_MEMBERS", List.of(),
                    p -> "PROPOSER".equals(text(p, "role")) ? "관리자 권한이 해제됐어요" : "관리자 권한을 받았어요"),
            new Spec("OWNER_TRANSFERRED", "새 대표 관리자", "TEAM_MEMBERS", List.of(),
                    p -> "대표 관리자를 넘겨받았어요"),
            new Spec("TEAM_DISBANDED", "대표 관리자를 뺀 팀 멤버 전원", "HOME", List.of(),
                    p -> "소속 팀이 해체됐어요 (%s)".formatted(text(p, "teamName"))),
            new Spec("OPERATOR_NEW_FEEDBACK", "Plint 운영자", "ADMIN_FEEDBACKS", List.of("serviceFeedbackId"),
                    p -> "새 피드백이 왔어요 (%s)".formatted(switch (text(p, "kind")) {
                        case "BUG" -> "버그";
                        case "INCONVENIENT" -> "불편";
                        case "SUGGESTION" -> "제안";
                        default -> "기타";
                    })),
            new Spec("OPERATOR_NEW_REPORT", "Plint 운영자", "ADMIN_JOB_POST", List.of("postId"),
                    p -> "%s 공고가 신고됐어요 (누적 %s건)".formatted(text(p, "teamName"), text(p, "reportCount"))));

    private static final Map<String, Spec> BY_TYPE = new LinkedHashMap<>();

    static {
        SPECS.forEach(spec -> BY_TYPE.put(spec.type(), spec));
    }

    public static Optional<Spec> find(String type) {
        return Optional.ofNullable(BY_TYPE.get(type));
    }

    /**
     * 화면 + 팀 + payload의 대상 id (없는 키는 뺌)
     */
    public static Map<String, Object> link(Spec spec, Long teamId, Map<String, Object> payload) {
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("screen", spec.screen());
        if (teamId != null) {
            link.put("teamId", teamId);
        }
        for (String key : spec.ids()) {
            if (payload.get(key) != null) {
                link.put(key, payload.get(key));
            }
        }
        return link;
    }

    private static String text(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? "" : String.valueOf(value);
    }
}
