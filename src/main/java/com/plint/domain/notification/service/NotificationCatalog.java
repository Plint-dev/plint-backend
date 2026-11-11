package com.plint.domain.notification.service;

import java.util.List;
import java.util.Optional;

/**
 * 팀 알림 설정에 나오는 알림 종류 · 묶음 · 기본 받는 방식 (정책서 15c).
 * 급한 것(담당 · 요청 · 기한 · 결정 · 권한 · 승인 대기 등)은 즉시, 나머지는 요약.
 * 지원 단계 알림(APPLICATION_STAGE)은 팀 밖 지원자에게 가므로 팀 설정에 없음 (늘 즉시)
 */
public final class NotificationCatalog {

    public static final String INSTANT = "INSTANT";
    public static final String DIGEST = "DIGEST";
    public static final String OFF = "OFF";

    private NotificationCatalog() {
    }

    /**
     * @param locked true면 바꿀 수 없음 (담당 이슈 알림은 늘 즉시)
     */
    public record Type(String type, String group, String defaultMode, boolean locked) {
    }

    public static final List<Type> TYPES = List.of(
            new Type("NEW_DOC_VERSION", "DOCUMENT", DIGEST, false),
            new Type("VERSION_CHECK_NEEDED", "DOCUMENT", DIGEST, false),
            new Type("RULE_RECHECK_DONE", "DOCUMENT", DIGEST, false),
            new Type("RULE_CHANGED", "DOCUMENT", DIGEST, false),
            new Type("NEW_ISSUE", "ISSUE", DIGEST, false),
            new Type("ISSUE_ASSIGNED", "ISSUE", INSTANT, true),
            new Type("DEADLINE_SOON", "ISSUE", INSTANT, false),
            new Type("OPINION_REQUESTED", "ISSUE", INSTANT, false),
            new Type("OPINION_ANSWERED", "ISSUE", DIGEST, false),
            new Type("DECISION_DONE", "ISSUE", INSTANT, false),
            new Type("OPEN_ISSUE_DIGEST", "ISSUE", DIGEST, false),
            new Type("TASK_UPDATE_CREATED", "TASK", DIGEST, false),
            new Type("TASK_ASSIGNED", "TASK", INSTANT, false),
            new Type("TASK_SCHEDULE_CHANGED", "TASK", DIGEST, false),
            new Type("REQ_CHANGED_ON_TASK", "TASK", DIGEST, false),
            new Type("TASK_UNBLOCKED", "TASK", INSTANT, false),
            new Type("FEEDBACK_SURGE", "FEEDBACK", DIGEST, false),
            new Type("AUTO_COLLECT_FAILED", "FEEDBACK", DIGEST, false),
            new Type("MEMBER_PENDING", "TEAM", INSTANT, false),
            new Type("INVITE_EXPIRED", "TEAM", DIGEST, false),
            new Type("ADMIN_CHANGED", "TEAM", INSTANT, false),
            new Type("OWNER_TRANSFERRED", "TEAM", INSTANT, false),
            new Type("NEW_APPLICANT", "RECRUIT", DIGEST, false),
            new Type("INTERVIEW_SELECTED", "RECRUIT", INSTANT, false));

    public static final List<String> DEFAULT_DIGEST_TIMES = List.of("09:00");

    public static Optional<Type> find(String type) {
        return TYPES.stream().filter(item -> item.type().equals(type)).findFirst();
    }
}
