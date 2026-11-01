package com.plint.domain.team.dto;

import java.util.List;

import com.plint.global.auth.Field;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamRole;

public record MemberResponse(
        Long memberId,
        Long userId,
        String name,
        TeamRole role,
        List<Job> jobs,
        List<Field> fields,
        List<MemberAction> actions, // 대표 관리자에게만, 아니면 null
        MemberBlockedReason blocked // 대표 관리자에게만
) {
}
