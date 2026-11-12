package com.plint.domain.team.dto;

public record TeamResponse(
        Long teamId,
        String name,
        String logoUrl,
        String emailDomain, // 팀 도메인, 없으면 null
        long memberCount // ACTIVE 멤버 수
) {
}
