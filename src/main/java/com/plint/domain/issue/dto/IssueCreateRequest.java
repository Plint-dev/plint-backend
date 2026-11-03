package com.plint.domain.issue.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 이슈 올리기 (ISS-02)
 *
 * @param assigneeId 비우면 기본 담당자 규칙으로
 * @param quote      원문에서 고른 문장 (최신 버전만)
 */
public record IssueCreateRequest(
        String title,
        String issueType,
        List<Long> requirementIds,
        Long assigneeId,
        LocalDate deadline,
        String description,
        Long feedbackId,
        Quote quote
) {

    /**
     * @param proposedText 바꾸자고 제안하는 문장 (선택)
     */
    public record Quote(Long versionId, Integer start, Integer end, String text, String proposedText) {
    }
}
