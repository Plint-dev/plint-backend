package com.plint.domain.version.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * @param versions  분석이 끝난 버전 (옛 버전부터)
 * @param decisions 승인돼 기획서에 반영된 결정 (최근 결정 먼저)
 */
public record VersionTimelineResponse(List<Version> versions, Decisions decisions) {

    /**
     * @param source           UPLOAD / PASTE / DECISION / MANUAL_ADD
     * @param requirementCount 이 버전의 요구사항 수
     * @param openIssueCount   이 버전이 최신이던 동안 끝까지 열려 있던 이슈 수 (최신 버전은 지금 열린 이슈 수)
     */
    public record Version(Long versionId, String version, LocalDate date, String source, int requirementCount,
                          int openIssueCount) {
    }

    public record Decisions(List<Decision> items, int page, int size, long totalElements, int totalPages,
                            boolean hasNext) {
    }

    /**
     * @param states 버전 → APPLIED(반영한 버전) / KEPT(결정 문장 그대로) / RECHECK(문장이 다시 바뀜) /
     *               INVALID(요구사항이 빠짐), 반영 전 버전은 null
     */
    public record Decision(Long issueId, String label, String title, LocalDate decidedAt, String appliedVersion,
                           Map<String, String> states) {
    }
}
