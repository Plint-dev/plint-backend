package com.plint.domain.auth.dto;

import com.plint.domain.user.entity.User;

public record UserSummaryResponse(
        Long id,
        String name,
        String email
) {

    public static UserSummaryResponse from(User user) {
        return new UserSummaryResponse(user.getId(), user.getName(), user.getEmail());
    }
}
