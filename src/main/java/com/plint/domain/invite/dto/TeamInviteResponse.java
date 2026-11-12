package com.plint.domain.invite.dto;

import java.util.List;

import com.plint.domain.invite.entity.TeamInviteStatus;
import com.plint.global.auth.Field;
import com.plint.global.auth.Job;

public record TeamInviteResponse(
        Long inviteId,
        String email,
        List<Job> jobs,
        List<Field> fields,
        TeamInviteStatus status, // SENT / EXPIRED
        Integer daysLeft // SENT일 때만
) {
}
