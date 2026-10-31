package com.plint.domain.team.dto;

public record TeamCreateResponse(
        Long teamId,
        String name,
        Long memberId,
        String role,
        TeamCreateNext next
) {
}
