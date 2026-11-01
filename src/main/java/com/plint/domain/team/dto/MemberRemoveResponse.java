package com.plint.domain.team.dto;

public record MemberRemoveResponse(
        Long memberId,
        int unassignedIssues,
        int unassignedTasks
) {
}
