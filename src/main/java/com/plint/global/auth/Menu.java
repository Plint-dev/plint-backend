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
    TASK,
    ISSUE,
    SCHEDULE,
    FEEDBACK,
    TEAM_RULE,
    MEMBER;

    private static final Set<Menu> COMMON = EnumSet.of(HOME, ISSUE, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);
    // 관리자는 직무와 상관없이 팀을 관리할 수 있어야 함 (관리자 홈 · 팀 규칙 · 멤버 · 역할)
    private static final Set<Menu> ADMIN = EnumSet.of(HOME, TEAM_RULE, MEMBER);

    /**
     * 직무 메뉴에 관리자 메뉴를 더함. 대표 관리자가 직무를 QA만 두면 멤버 · 역할 화면이 사라져
     * 아무도 직무 · 권한을 바꿀 수 없던 문제
     */
    public static List<Menu> visibleTo(Set<Job> jobs, boolean isAdmin) {
        if (!isAdmin) {
            return visibleTo(jobs);
        }
        EnumSet<Menu> menus = EnumSet.copyOf(ADMIN);
        menus.addAll(visibleTo(jobs));
        return List.copyOf(menus);
    }

    /**
     * 직무별 메뉴 (프론트 README 기준). 직무가 여러 개면 합침
     * <ul>
     *     <li>기획: 공통 + 기획서 · 요구사항</li>
     *     <li>개발(프론트 · 백엔드): 공통 + 기획서 · 태스크</li>
     *     <li>디자인 · QA: 기획서 · 이슈</li>
     *     <li>직무 미정: 공통 (홈 · 이슈 · 일정 · 피드백 · 팀 규칙 · 멤버)</li>
     * </ul>
     */
    public static List<Menu> visibleTo(Set<Job> jobs) {
        if (jobs.isEmpty()) {
            return List.copyOf(COMMON);
        }
        EnumSet<Menu> menus = EnumSet.noneOf(Menu.class);
        if (jobs.contains(Job.PLANNER)) {
            menus.addAll(COMMON);
            menus.add(DOCUMENT);
            menus.add(REQUIREMENT);
        }
        if (jobs.stream().anyMatch(Job::isDeveloper)) {
            menus.addAll(COMMON);
            menus.add(DOCUMENT);
            menus.add(TASK);
        }
        if (jobs.contains(Job.DESIGN) || jobs.contains(Job.QA)) {
            menus.add(DOCUMENT);
            menus.add(ISSUE);
        }
        return List.copyOf(menus);
    }
}
