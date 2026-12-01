package com.plint.domain.team.dto;

public record TeamResponse(
        Long teamId,
        String name,
        String logoUrl, // 1시간 동안 열리는 링크, 없으면 null
        String brandColor, // #RRGGBB, 없으면 null (기본 색)
        String emailDomain, // 팀 도메인, 없으면 null
        long memberCount // ACTIVE 멤버 수
) {
}
