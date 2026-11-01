package com.plint.domain.invite.dto;

import java.time.OffsetDateTime;

import com.plint.domain.invite.entity.TeamInviteStatus;

public record TeamInviteResendResponse(
        Long inviteId,
        TeamInviteStatus status,
        OffsetDateTime expiresAt
) {
}
