package com.plint.domain.invite.dto;

import java.time.OffsetDateTime;

public record InviteRemindResponse(
        OffsetDateTime nextAvailableAt
) {
}
