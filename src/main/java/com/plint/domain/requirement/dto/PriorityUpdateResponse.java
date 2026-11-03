package com.plint.domain.requirement.dto;

public record PriorityUpdateResponse(
        Long requirementId,
        String priority,
        boolean priorityConfirmed // 항상 true
) {
}
