package com.plint.domain.invite.dto;

import com.plint.domain.invite.entity.TeamInviteStatus;

public record TeamInviteRejectResponse(
        Long inviteId,
        TeamInviteStatus status
) {
}
