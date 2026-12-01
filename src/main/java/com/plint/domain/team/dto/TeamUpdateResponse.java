package com.plint.domain.team.dto;

public record TeamUpdateResponse(
        Long teamId,
        String name,
        String logoUrl,
        String brandColor,
        String emailDomain
) {
}
