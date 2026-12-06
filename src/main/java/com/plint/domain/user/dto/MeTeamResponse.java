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
        List<Menu> menus, // 직무로 계산한 보이는 메뉴 (관리자는 홈 · 팀 규칙 · 멤버를 더함)
        boolean isTeamNamed, // 시작하기 · 팀 이름을 한 번이라도 정했는지 (되돌려도 true, TC-5)
        boolean hasInvited // 시작하기 · 팀원을 초대한 적이 있는지
) {

    public static MeTeamResponse from(TeamMembershipRow row) {
        Set<Job> jobs = row.jobs().stream()
                .map(Job::valueOf)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Job.class)));
        return new MeTeamResponse(row.teamId(), row.teamName(), row.memberId(), row.status(),
                row.isAdmin(), row.isOwner(), row.jobs(), row.fields(), Menu.visibleTo(jobs, row.isAdmin()), row.teamNamed(),
                row.invited());
    }
}
