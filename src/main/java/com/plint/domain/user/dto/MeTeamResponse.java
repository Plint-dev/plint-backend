package com.plint.domain.user.dto;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.plint.domain.user.repository.UserTeamQueryRepository.TeamMembershipRow;
import com.plint.global.auth.Job;
import com.plint.global.auth.Menu;

public record MeTeamResponse(
        Long teamId,
        String teamName,
        Long memberId,
        String status,
        boolean isAdmin,
        boolean isOwner,
        List<String> jobs,
        List<String> fields,
        List<Menu> menus // 직무로 계산한 보이는 메뉴
) {

    public static MeTeamResponse from(TeamMembershipRow row) {
        Set<Job> jobs = row.jobs().stream()
                .map(Job::valueOf)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Job.class)));
        return new MeTeamResponse(row.teamId(), row.teamName(), row.memberId(), row.status(),
                row.isAdmin(), row.isOwner(), row.jobs(), row.fields(), Menu.visibleTo(jobs));
    }
}
