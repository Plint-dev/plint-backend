package com.plint.domain.user.dto;

import java.util.List;

public record MeResponse(
        Long id,
        String name,
        String email,
        String profileImageUrl, // 없으면 null (글자 아바타)
        List<String> loginMethods,
        List<MeTeamResponse> teams,
        int unreadNotifications
) {
}
