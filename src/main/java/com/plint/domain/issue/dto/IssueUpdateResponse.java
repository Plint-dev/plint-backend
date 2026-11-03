package com.plint.domain.issue.dto;

import java.time.LocalDate;

public record IssueUpdateResponse(
        Long issueId,
        IssuePerson assignee,
        LocalDate deadline,
        String issueType
) {
}
