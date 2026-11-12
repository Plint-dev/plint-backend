package com.plint.domain.version.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * @param steps     앞 버전 다음부터 뒤 버전까지, 분석이 끝난 버전마다 바로 앞 버전과의 차이 (옛 버전부터)
 * @param newIssues 이 구간 버전에서 찾은 이슈 (kind가 ALL · NEW_ISSUE일 때만)
 */
public record VersionCompareResponse(Range from, Range to, List<Step> steps, List<NewIssue> newIssues) {

    public record Range(Long versionId, String version) {
    }

    /**
     * @param reason 버전이 생긴 이유 (UPLOAD / PASTE / DECISION / MANUAL_ADD)
     * @param counts 종류별 변경 수 (kind와 관계없이 전체)
     * @param rows   kind에 맞는 변경 줄 5개까지
     * @param more   5줄 넘는 나머지 수
     */
    public record Step(Long versionId, String version, LocalDate date, String reason, Counts counts, List<Row> rows,
                       int more) {
    }

    public record Counts(int modified, int added, int deleted) {
    }

    /**
     * @param type          MODIFIED / ADDED / DELETED
     * @param oldText       앞 버전 문장 (ADDED면 null)
     * @param newText       뒤 버전 문장 (DELETED면 null)
     * @param decisionLabel 결정으로 바뀌었으면 그 이슈 번호 (예: I-04)
     */
    public record Row(String type, Long requirementId, String label, String section, String oldText, String newText,
                      String decisionLabel) {
    }

    /**
     * @param detectType AI가 찾은 종류 (CONTRADICTION · AMBIGUOUS · MISSING 등, 직접 올린 이슈면 null)
     */
    public record NewIssue(Long issueId, String label, String title, String detectType, String severity,
                           String version) {
    }
}
