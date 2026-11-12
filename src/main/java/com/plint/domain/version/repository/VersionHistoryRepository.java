package com.plint.domain.version.repository;

import java.time.OffsetDateTime;
import java.util.List;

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

    public record NewIssue(Long issueId, int issueNo, String title, String severity, Long versionId) {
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
                        SELECT issue_id, issue_no, title, severity, detected_version_id FROM issues
                        WHERE detected_version_id IN (:ids) ORDER BY issue_no
                        """)
                .param("ids", versionIds)
                .query((rs, rowNum) -> new NewIssue(rs.getLong("issue_id"), rs.getInt("issue_no"),
                        rs.getString("title"), rs.getString("severity"), rs.getLong("detected_version_id")))
                .list();
    }
}
