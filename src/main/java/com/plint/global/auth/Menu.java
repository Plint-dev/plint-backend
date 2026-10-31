package com.plint.global.auth;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 사이드바 메뉴. 순서는 화면 표시 순서
 */
public enum Menu {
    HOME,
    DOCUMENT,
    REQUIREMENT,
    ISSUE,
    TASK,
    SCHEDULE,
    FEEDBACK,
    TEAM_RULE,
    MEMBER;

    private static final Set<Menu> COMMON = EnumSet.of(HOME, ISSUE, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);

    /**
     * 공통 메뉴 + 직무별 메뉴 (기획 → 기획서 · 요구사항, 개발 → 태스크). 직무가 여러 개면 합침, 직무 미정이면 공통만
     */
    public static List<Menu> visibleTo(Set<Job> jobs) {
        EnumSet<Menu> menus = EnumSet.copyOf(COMMON);
        if (jobs.contains(Job.PLANNER)) {
            menus.add(DOCUMENT);
            menus.add(REQUIREMENT);
        }
        if (jobs.stream().anyMatch(Job::isDeveloper)) {
            menus.add(TASK);
        }
        return List.copyOf(menus);
    }
}
