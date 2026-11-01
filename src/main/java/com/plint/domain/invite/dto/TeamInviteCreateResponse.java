package com.plint.domain.invite.dto;

import java.time.OffsetDateTime;

public record TeamInviteCreateResponse(
        Long inviteId,
        String inviteUrl,
        OffsetDateTime expiresAt
) {
}
