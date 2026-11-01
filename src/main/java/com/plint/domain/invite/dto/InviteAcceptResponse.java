package com.plint.domain.invite.dto;

import com.plint.domain.team.entity.TeamMemberStatus;

public record InviteAcceptResponse(
        Long teamId,
        TeamMemberStatus memberStatus
) {
}
