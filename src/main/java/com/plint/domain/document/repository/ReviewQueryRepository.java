package com.plint.domain.document.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 원문 검토(DOC-10) 조회. 버전의 이슈 = 이 버전에서 찾은 이슈 + 이 버전 요구사항에 걸린 이슈
 */
@Repository
@RequiredArgsConstructor
public class ReviewQueryRepository {

    private final JdbcClient jdbcClient;

    public record IssueRow(Long issueId, int issueNo, String title, String summary, String detectType,
                           String severity, String status, Integer quoteStart, Integer quoteEnd) {
    }

    /**
     * 이슈에 걸린 요구사항 중 이 버전에 있는 것 (위치 · 섹션 · 분야)
     */
    public record LinkRow(Long issueId, Long requirementId, int reqNo, Integer start, Integer end, String sectionTitle,
                          Set<String> fields) {
    }

    public List<IssueRow> issues(Long projectId, Long versionId) {
        return jdbcClient.sql("""
                        SELECT i.issue_id, i.issue_no, i.title, i.summary, i.detect_type, i.severity, i.status,
                               i.quote_start, i.quote_end
                        FROM issues i
                        WHERE i.project_id = :projectId
                          AND (i.detected_version_id = :versionId OR EXISTS (
                              SELECT 1 FROM issue_requirements ir
                              JOIN requirement_revisions rr ON rr.requirement_id = ir.requirement_id
                              WHERE ir.issue_id = i.issue_id AND rr.document_version_id = :versionId))
                        """)
                .param("projectId", projectId)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new IssueRow(rs.getLong("issue_id"), rs.getInt("issue_no"), rs.getString("title"),
                        rs.getString("summary"), rs.getString("detect_type"), rs.getString("severity"),
                        rs.getString("status"), (Integer) rs.getObject("quote_start"), (Integer) rs.getObject("quote_end")))
                .list();
    }

    public List<LinkRow> links(Long projectId, Long versionId) {
        return jdbcClient.sql("""
                        SELECT ir.issue_id, r.requirement_id, r.req_no, rr.start_offset, rr.end_offset, rr.section_title,
                               r.fields
                        FROM issue_requirements ir
                        JOIN issues i ON i.issue_id = ir.issue_id
                        JOIN requirements r ON r.requirement_id = ir.requirement_id
                        JOIN requirement_revisions rr ON rr.requirement_id = r.requirement_id
                        WHERE i.project_id = :projectId AND rr.document_version_id = :versionId
                        ORDER BY rr.start_offset NULLS LAST, r.req_no
                        """)
                .param("projectId", projectId)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new LinkRow(rs.getLong("issue_id"), rs.getLong("requirement_id"),
                        rs.getInt("req_no"), (Integer) rs.getObject("start_offset"), (Integer) rs.getObject("end_offset"),
                        rs.getString("section_title"), fields(rs.getArray("fields"))))
                .list();
    }

    /**
     * 나에게 의견을 요청했고 아직 답하지 않은 이슈
     */
    public Set<Long> requestedTo(Long userId, Long projectId) {
        return new HashSet<>(jdbcClient.sql("""
                        SELECT DISTINCT req.issue_id FROM opinions o
                        JOIN opinion_requests req ON req.opinion_request_id = o.opinion_request_id
                        JOIN issues i ON i.issue_id = req.issue_id
                        WHERE o.user_id = :userId AND o.answered_at IS NULL AND i.project_id = :projectId
                        """)
                .param("userId", userId)
                .param("projectId", projectId)
                .query(Long.class)
                .list());
    }

    /**
     * 바로 앞 버전과 문장이 달라진 요구사항 (앞 버전에 없던 요구사항은 제외)
     */
    public Set<Long> changedSincePrevious(Long projectId, Long versionId) {
        return new HashSet<>(jdbcClient.sql("""
                        WITH current AS (
                            SELECT major, minor FROM document_versions WHERE document_version_id = :versionId
                        ), previous AS (
                            SELECT v.document_version_id FROM document_versions v, current c
                            WHERE v.project_id = :projectId AND (v.major, v.minor) < (c.major, c.minor)
                            ORDER BY v.major DESC, v.minor DESC LIMIT 1
                        )
                        SELECT cur.requirement_id FROM requirement_revisions cur
                        JOIN requirement_revisions prev ON prev.requirement_id = cur.requirement_id
                        WHERE cur.document_version_id = :versionId
                          AND prev.document_version_id = (SELECT document_version_id FROM previous)
                          AND prev.text <> cur.text
                        """)
                .param("projectId", projectId)
                .param("versionId", versionId)
                .query(Long.class)
                .list());
    }

    private static Set<String> fields(Array array) throws SQLException {
        if (array == null) {
            return Set.of();
        }
        return new LinkedHashSet<>(Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList());
    }
}
