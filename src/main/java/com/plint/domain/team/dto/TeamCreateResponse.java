package com.plint.domain.team.dto;

public record TeamCreateResponse(
        Long teamId,
        String name,
        String emailDomain,
        Long memberId,
        String role,
        TeamCreateNext next
) {
}
