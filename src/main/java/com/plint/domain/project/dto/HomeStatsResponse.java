package com.plint.domain.project.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 홈 대시보드 통계 (TEAM-21). 기간은 월요일 ~ 일요일 (한국 시간)
 *
 * @param team    팀 전체 프로젝트의 날짜별 새 이슈 수 (왼쪽 위 "이번 주 이슈")
 * @param project 고른 프로젝트의 날짜별 새 이슈 · 해결 수 (오른쪽 위 "프로젝트 이슈")
 */
public record HomeStatsResponse(LocalDate weekStart, LocalDate weekEnd, Team team, Project project) {

    /**
     * @param busyThreshold 하루 새 이슈가 이 수 이상이면 busy
     * @param previousTotal 지난주 새 이슈 수
     */
    public record Team(List<TeamDay> days, int total, int previousTotal, int busyThreshold) {
    }

    public record TeamDay(LocalDate date, int created, boolean busy) {
    }

    /**
     * @param open 지금 결정 전(DISCUSSION · REQUESTING · HELD) 이슈 수
     */
    public record Project(List<ProjectDay> days, int createdTotal, int resolvedTotal, int previousCreatedTotal,
                          int previousResolvedTotal, int open) {
    }

    /**
     * @param resolved 그날 결정되거나 닫힌 이슈 수
     */
    public record ProjectDay(LocalDate date, int created, int resolved) {
    }
}
