package com.plint.domain.version.repository;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 버전 비교 · 타임라인 조회
 */
@Repository
@RequiredArgsConstructor
public class VersionHistoryRepository {

    private final JdbcClient jdbcClient;

    public record Version(Long versionId, int major, int minor, String source, String status,
                          OffsetDateTime createdAt) {

        public String label() {
            return minor == 0 ? "v" + major : "v" + major + "." + minor;
        }

        public boolean ready() {
            return "READY".equals(status);
        }
    }

    /**
     * @param before 앞 버전 문장 (새로 생긴 요구사항이면 null)
     * @param after  뒤 버전 문장 (빠진 요구사항이면 null)
     * @param issueNo 뒤 버전에 반영된 결정의 이슈 번호 (결정으로 바뀐 게 아니면 null)
     */
    public record Change(Long requirementId, int reqNo, String section, String before, String after, Integer issueNo) {
    }

    public record NewIssue(Long issueId, int issueNo, String title, String detectType, String severity, Long versionId) {
    }

    /**
     * 프로젝트의 모든 버전 (옛 버전부터)
     */
    public List<Version> versions(Long projectId) {
        return jdbcClient.sql("""
                        SELECT document_version_id, major, minor, source, status, created_at FROM document_versions
                        WHERE project_id = :projectId ORDER BY major, minor
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new Version(rs.getLong("document_version_id"), rs.getInt("major"),
                        rs.getInt("minor"), rs.getString("source"), rs.getString("status"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    /**
     * 두 버전 사이에 문장이 바뀌거나 생기거나 빠진 요구사항 (요구사항 번호 순)
     */
    public List<Change> changes(Long projectId, Long fromId, Long toId) {
        return jdbcClient.sql("""
                        SELECT r.requirement_id, r.req_no, COALESCE(cur.section_title, prev.section_title) AS section,
                               prev.text AS before, cur.text AS after,
                               (SELECT i.issue_no FROM decisions d
                                JOIN decision_changes dc ON dc.decision_id = d.decision_id
                                JOIN issues i ON i.issue_id = d.issue_id
                                WHERE d.applied_version_id = :toId AND dc.requirement_id = r.requirement_id
                                ORDER BY d.decided_at DESC LIMIT 1) AS issue_no
                        FROM requirements r
                        LEFT JOIN requirement_revisions prev
                               ON prev.requirement_id = r.requirement_id AND prev.document_version_id = :fromId
                        LEFT JOIN requirement_revisions cur
                               ON cur.requirement_id = r.requirement_id AND cur.document_version_id = :toId
                        WHERE r.project_id = :projectId
                          AND (prev.requirement_revision_id IS NOT NULL OR cur.requirement_revision_id IS NOT NULL)
                          AND prev.text IS DISTINCT FROM cur.text
                        ORDER BY r.req_no
                        """)
                .param("projectId", projectId)
                .param("fromId", fromId)
                .param("toId", toId)
                .query((rs, rowNum) -> new Change(rs.getLong("requirement_id"), rs.getInt("req_no"),
                        rs.getString("section"), rs.getString("before"), rs.getString("after"),
                        (Integer) rs.getObject("issue_no")))
                .list();
    }

    /**
     * 이 버전들에서 찾은 이슈 (이슈 번호 순)
     */
    public List<NewIssue> issuesDetectedIn(List<Long> versionIds) {
        if (versionIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                        SELECT issue_id, issue_no, title, detect_type, severity, detected_version_id FROM issues
                        WHERE detected_version_id IN (:ids) ORDER BY issue_no
                        """)
                .param("ids", versionIds)
                .query((rs, rowNum) -> new NewIssue(rs.getLong("issue_id"), rs.getInt("issue_no"),
                        rs.getString("title"), rs.getString("detect_type"), rs.getString("severity"),
                        rs.getLong("detected_version_id")))
                .list();
    }

    /**
     * @param closedAt 결정 · 닫힌 시각 (아직 열려 있으면 null)
     */
    public record IssueSpan(OffsetDateTime createdAt, OffsetDateTime closedAt) {
    }

    /**
     * @param appliedVersionId 반영한 버전
     */
    public record AppliedDecision(Long decisionId, Long issueId, int issueNo, String title,
                                  OffsetDateTime decidedAt, Long appliedVersionId) {
    }

    /**
     * @param afterText 결정 뒤 문장 (요구사항을 지우는 결정이면 null)
     */
    public record DecisionChange(Long decisionId, Long requirementId, String afterText) {
    }

    /**
     * 버전마다 요구사항 문장 수
     */
    public Map<Long, Integer> requirementCounts(Long projectId) {
        Map<Long, Integer> counts = new HashMap<>();
        jdbcClient.sql("""
                        SELECT rr.document_version_id, COUNT(*) AS count FROM requirement_revisions rr
                        JOIN document_versions v ON v.document_version_id = rr.document_version_id
                        WHERE v.project_id = :projectId GROUP BY rr.document_version_id
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> counts.put(rs.getLong(1), rs.getInt(2)))
                .list();
        return counts;
    }

    /**
     * 프로젝트 이슈가 열려 있던 기간. 열린 상태(DISCUSSION · REQUESTING · HELD)면 closedAt null,
     * 아니면 결정 시각 (결정 없이 닫혔으면 마지막으로 바뀐 시각)
     */
    public List<IssueSpan> issueSpans(Long projectId) {
        return jdbcClient.sql("""
                        SELECT i.created_at,
                               CASE WHEN i.status IN ('DISCUSSION', 'REQUESTING', 'HELD') THEN NULL
                                    ELSE COALESCE(d.decided_at, i.updated_at) END AS closed_at
                        FROM issues i LEFT JOIN decisions d ON d.issue_id = i.issue_id
                        WHERE i.project_id = :projectId
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new IssueSpan(rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("closed_at", OffsetDateTime.class)))
                .list();
    }

    public long countAppliedDecisions(Long projectId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM decisions d JOIN issues i ON i.issue_id = d.issue_id
                        WHERE i.project_id = :projectId AND d.result = 'APPROVED' AND d.applied_version_id IS NOT NULL
                        """)
                .param("projectId", projectId)
                .query(Long.class)
                .single();
    }

    /**
     * 승인돼 기획서에 반영된 결정 (최근 결정 먼저)
     */
    public List<AppliedDecision> appliedDecisions(Long projectId, int offset, int limit) {
        return jdbcClient.sql("""
                        SELECT d.decision_id, i.issue_id, i.issue_no, i.title, d.decided_at, d.applied_version_id
                        FROM decisions d JOIN issues i ON i.issue_id = d.issue_id
                        WHERE i.project_id = :projectId AND d.result = 'APPROVED' AND d.applied_version_id IS NOT NULL
                        ORDER BY d.decided_at DESC, d.decision_id DESC
                        OFFSET :offset LIMIT :limit
                        """)
                .param("projectId", projectId)
                .param("offset", offset)
                .param("limit", limit)
                .query((rs, rowNum) -> new AppliedDecision(rs.getLong("decision_id"), rs.getLong("issue_id"),
                        rs.getInt("issue_no"), rs.getString("title"), rs.getObject("decided_at", OffsetDateTime.class),
                        rs.getLong("applied_version_id")))
                .list();
    }

    public List<DecisionChange> decisionChanges(List<Long> decisionIds) {
        if (decisionIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                        SELECT decision_id, requirement_id, after_text FROM decision_changes
                        WHERE decision_id IN (:ids) ORDER BY decision_change_id
                        """)
                .param("ids", decisionIds)
                .query((rs, rowNum) -> new DecisionChange(rs.getLong("decision_id"), rs.getLong("requirement_id"),
                        rs.getString("after_text")))
                .list();
    }

    /**
     * 요구사항들의 버전별 문장 (requirementId → versionId → 문장)
     */
    public Map<Long, Map<Long, String>> texts(List<Long> requirementIds) {
        Map<Long, Map<Long, String>> texts = new HashMap<>();
        if (requirementIds.isEmpty()) {
            return texts;
        }
        jdbcClient.sql("""
                        SELECT requirement_id, document_version_id, text FROM requirement_revisions
                        WHERE requirement_id IN (:ids)
                        """)
                .param("ids", requirementIds)
                .query((rs, rowNum) -> texts.computeIfAbsent(rs.getLong(1), k -> new HashMap<>())
                        .put(rs.getLong(2), rs.getString(3)))
                .list();
        return texts;
    }
}
