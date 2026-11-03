package com.plint.domain.issue.dto;

public record IssueCreateResponse(
        Long issueId,
        String label,
        String status,
        IssuePerson assignee
) {
}
