package com.plint.domain.project.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.project.dto.HomeStatsResponse;
import com.plint.domain.project.repository.HomeStatsRepository;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.util.KstTime;

/**
 * 홈 대시보드 통계 (TEAM-21). 프로젝트 팀 멤버 누구나
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class HomeStatsService {

    // 하루 새 이슈가 이만큼 이상이면 "이슈 많은 날"
    static final int BUSY_THRESHOLD = 10;

    private final HomeStatsRepository homeStatsRepository;
    private final TeamPermission teamPermission;

    /**
     * @param date 이 날짜가 든 주 (없으면 오늘)
     */
    public HomeStatsResponse stats(Long userId, Long projectId, LocalDate date) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        LocalDate weekStart = (date == null ? LocalDate.now(KstTime.ZONE) : date)
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        OffsetDateTime from = startOf(weekStart);
        OffsetDateTime to = startOf(weekStart.plusWeeks(1));
        OffsetDateTime previousFrom = startOf(weekStart.minusWeeks(1));

        Map<LocalDate, Integer> teamCreated = homeStatsRepository.createdByTeam(membership.teamId(), from, to);
        Map<LocalDate, Integer> created = homeStatsRepository.createdByProject(projectId, from, to);
        Map<LocalDate, Integer> resolved = homeStatsRepository.resolvedByProject(projectId, from, to);

        List<HomeStatsResponse.TeamDay> teamDays = new ArrayList<>();
        List<HomeStatsResponse.ProjectDay> projectDays = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            LocalDate day = weekStart.plusDays(i);
            int count = teamCreated.getOrDefault(day, 0);
            teamDays.add(new HomeStatsResponse.TeamDay(day, count, count >= BUSY_THRESHOLD));
            projectDays.add(new HomeStatsResponse.ProjectDay(day, created.getOrDefault(day, 0),
                    resolved.getOrDefault(day, 0)));
        }

        HomeStatsResponse.Team team = new HomeStatsResponse.Team(teamDays, sum(teamCreated),
                sum(homeStatsRepository.createdByTeam(membership.teamId(), previousFrom, from)), BUSY_THRESHOLD);
        HomeStatsResponse.Project project = new HomeStatsResponse.Project(projectDays, sum(created), sum(resolved),
                sum(homeStatsRepository.createdByProject(projectId, previousFrom, from)),
                sum(homeStatsRepository.resolvedByProject(projectId, previousFrom, from)),
                homeStatsRepository.countOpen(projectId));
        return new HomeStatsResponse(weekStart, weekStart.plusDays(6), team, project);
    }

    private static OffsetDateTime startOf(LocalDate day) {
        return day.atStartOfDay(KstTime.ZONE).toOffsetDateTime();
    }

    private static int sum(Map<LocalDate, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }
}
