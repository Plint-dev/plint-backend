package com.plint.domain.user.dto;

import java.util.List;

public record MeResponse(
        Long id,
        String name,
        String email,
        List<String> loginMethods,
        List<MeTeamResponse> teams,
        int unreadNotifications
) {
}
