package com.plint.domain.user.dto;

import java.util.List;

import com.plint.domain.user.repository.UserTeamQueryRepository.TeamMembershipRow;

/**
 * 보이는 메뉴(menus)는 직무 · 권한 규칙과 함께 권한 공통 모듈(#10)에서 추가
 */
public record MeTeamResponse(
        Long teamId,
        String teamName,
        Long memberId,
        String status,
        boolean isAdmin,
        boolean isOwner,
        List<String> jobs,
        List<String> fields
) {

    public static MeTeamResponse from(TeamMembershipRow row) {
        return new MeTeamResponse(row.teamId(), row.teamName(), row.memberId(), row.status(),
                row.isAdmin(), row.isOwner(), row.jobs(), row.fields());
    }
}
