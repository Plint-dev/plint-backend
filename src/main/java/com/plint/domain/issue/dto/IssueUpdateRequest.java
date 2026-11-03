package com.plint.domain.issue.dto;

import java.time.LocalDate;

/**
 * 보낸 칸만 바뀜 (ISS-04)
 */
public record IssueUpdateRequest(
        Long assigneeId,
        LocalDate deadline,
        String issueType
) {
}
