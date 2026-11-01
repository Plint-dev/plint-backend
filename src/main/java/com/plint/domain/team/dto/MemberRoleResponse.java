package com.plint.domain.team.dto;

import com.plint.global.auth.TeamRole;

public record MemberRoleResponse(
        Long memberId,
        TeamRole role
) {
}
