package com.plint.domain.team.dto;

public record TeamResponse(
        Long teamId,
        String name,
        String logoUrl,
        long memberCount // ACTIVE 멤버 수
) {
}
