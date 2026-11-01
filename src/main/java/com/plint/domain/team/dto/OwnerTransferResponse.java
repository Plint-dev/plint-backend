package com.plint.domain.team.dto;

import com.plint.global.auth.TeamRole;

public record OwnerTransferResponse(
        Long ownerMemberId,
        TeamRole myRole
) {
}
