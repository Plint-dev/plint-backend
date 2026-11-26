package com.plint.domain.requirement.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 요구사항 표 · 상세 조회 (REQ-01 · 02). 최신 버전 기준, 바뀜 여부는 바로 앞 버전과 비교
 */
@Repository
@RequiredArgsConstructor
public class RequirementQueryRepository {

    private static final String OPEN_STATUSES = "('DISCUSSION', 'REQUESTING', 'HELD')";

    private final JdbcClient jdbcClient;

    /**
     * @param latestText   최신 버전 문장 (최신에서 빠졌으면 null)
     * @param previousText 바로 앞 버전 문장 (앞 버전이 없거나 그때 없었으면 null)
     * @param changedAt    지금 문장이 처음 나타난 시각 (최신에서 빠졌으면 null)
     */
    public record Row(Long requirementId, int reqNo, List<String> fields, String priority, boolean priorityConfirmed,
                      String latestText, String latestSection, Integer start, LocalDateTime changedAt,
                      String previousText, String previousSection, int openIssues) {
    }

    /**
     * @param start 원문 글자 위치 (없으면 null)
     */
    public record Revision(Long versionId, String version, String text, String sectionTitle, Integer start,
                           Integer end) {
    }

    public record VersionLabel(Long versionId, String version) {
    }

    public record DecisionRow(int issueNo, LocalDate decidedAt, String reason) {
    }

    public record Basic(Long requirementId, Long projectId, int reqNo, List<String> fields, String priority,
                        boolean priorityConfirmed) {
    }

    /**
     * 분석이 끝난(READY) 최신 · 바로 앞 버전 id (없으면 null). 새 버전을 확인하는 중에는 그 앞 버전까지
     */
    public record Versions(Long latest, Long previous) {
    }

    public Versions versions(Long projectId) {
        List<Long> ids = jdbcClient.sql("""
                        SELECT document_version_id FROM document_versions WHERE project_id = :projectId AND status = 'READY'
                        ORDER BY major DESC, minor DESC LIMIT 2
                        """)
                .param("projectId", projectId)
                .query(Long.class)
                .list();
        return new Versions(ids.isEmpty() ? null : ids.get(0), ids.size() < 2 ? null : ids.get(1));
    }

    /**
     * 최신 버전에 있거나 바로 앞 버전에서 빠진 요구사항
     */
    public List<Row> rows(Long projectId, Versions versions) {
        return jdbcClient.sql("""
                        SELECT r.requirement_id, r.req_no, r.fields, r.priority, r.priority_confirmed,
                               cur.text AS latest_text, cur.section_title AS latest_section, cur.start_offset,
                               changed.changed_at, prev.text AS previous_text, prev.section_title AS previous_section,
                               (SELECT COUNT(*) FROM issue_requirements ir JOIN issues i ON i.issue_id = ir.issue_id
                                WHERE ir.requirement_id = r.requirement_id AND i.status IN %s) AS open_issues
                        FROM requirements r
                        LEFT JOIN requirement_revisions cur
                               ON cur.requirement_id = r.requirement_id AND cur.document_version_id = :latest
                        LEFT JOIN requirement_revisions prev
                               ON prev.requirement_id = r.requirement_id AND prev.document_version_id = :previous
                        -- 지금 문장이 처음 나타난 시각: 마지막으로 다른 문장이던 버전 뒤로 같은 문장 중 가장 이른 기록
                        LEFT JOIN LATERAL (
                            SELECT MIN(same.created_at) AS changed_at
                            FROM requirement_revisions same
                            JOIN document_versions sv ON sv.document_version_id = same.document_version_id
                            WHERE same.requirement_id = r.requirement_id AND same.text = cur.text AND sv.status = 'READY'
                              AND (sv.major, sv.minor) > COALESCE((
                                  SELECT (dv.major, dv.minor) FROM requirement_revisions diff
                                  JOIN document_versions dv ON dv.document_version_id = diff.document_version_id
                                  WHERE diff.requirement_id = r.requirement_id AND diff.text <> cur.text AND dv.status = 'READY'
                                  ORDER BY dv.major DESC, dv.minor DESC LIMIT 1), (-1, -1))
                        ) changed ON true
                        WHERE r.project_id = :projectId
                          AND (cur.requirement_revision_id IS NOT NULL OR prev.requirement_revision_id IS NOT NULL)
                        """.formatted(OPEN_STATUSES))
                .param("projectId", projectId)
                .param("latest", versions.latest())
                .param("previous", versions.previous() == null ? -1L : versions.previous())
                .query((rs, rowNum) -> {
                    Timestamp changedAt = rs.getTimestamp("changed_at");
                    return new Row(rs.getLong("requirement_id"), rs.getInt("req_no"), fields(rs.getArray("fields")),
                            rs.getString("priority"), rs.getBoolean("priority_confirmed"), rs.getString("latest_text"),
                            rs.getString("latest_section"), (Integer) rs.getObject("start_offset"),
                            changedAt == null ? null : changedAt.toLocalDateTime(), rs.getString("previous_text"),
                            rs.getString("previous_section"), rs.getInt("open_issues"));
                })
                .list();
    }

    public Optional<Basic> basic(Long requirementId) {
        return jdbcClient.sql("""
                        SELECT requirement_id, project_id, req_no, fields, priority, priority_confirmed
                        FROM requirements WHERE requirement_id = :id
                        """)
                .param("id", requirementId)
                .query((rs, rowNum) -> new Basic(rs.getLong("requirement_id"), rs.getLong("project_id"),
                        rs.getInt("req_no"), fields(rs.getArray("fields")), rs.getString("priority"),
                        rs.getBoolean("priority_confirmed")))
                .optional();
    }

    /**
     * 문장 이력 (최신 버전 먼저). 확인 중인 새 버전의 문장은 확정 전이라 뺌
     */
    public List<Revision> revisions(Long requirementId) {
        return jdbcClient.sql("""
                        SELECT v.document_version_id, v.major, v.minor, rr.text, rr.section_title, rr.start_offset,
                               rr.end_offset
                        FROM requirement_revisions rr JOIN document_versions v ON v.document_version_id = rr.document_version_id
                        WHERE rr.requirement_id = :id AND v.status = 'READY' ORDER BY v.major DESC, v.minor DESC
                        """)
                .param("id", requirementId)
                .query((rs, rowNum) -> new Revision(rs.getLong("document_version_id"),
                        label(rs.getInt("major"), rs.getInt("minor")), rs.getString("text"), rs.getString("section_title"),
                        rs.getObject("start_offset", Integer.class), rs.getObject("end_offset", Integer.class)))
                .list();
    }

    /**
     * 분석이 끝난(READY) 버전, 오래된 순
     */
    public List<VersionLabel> readyVersions(Long projectId) {
        return jdbcClient.sql("""
                        SELECT document_version_id, major, minor FROM document_versions
                        WHERE project_id = :projectId AND status = 'READY' ORDER BY major, minor
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new VersionLabel(rs.getLong("document_version_id"),
                        label(rs.getInt("major"), rs.getInt("minor"))))
                .list();
    }

    /**
     * 문단 [from, at] 안에서 시작하는 문장 수 (at에 걸친 문장까지 셈)
     */
    public int countSentences(Long versionId, int from, int at) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM document_sentences
                        WHERE document_version_id = :versionId AND start_offset >= :from AND start_offset <= :at
                        """)
                .param("versionId", versionId)
                .param("from", from)
                .param("at", at)
                .query(Integer.class)
                .single();
    }

    private static String label(int major, int minor) {
        return minor == 0 ? "v" + major : "v" + major + "." + minor;
    }

    /**
     * 이 요구사항 문장을 바꾼 가장 최근 승인 결정
     */
    public Optional<DecisionRow> lastDecision(Long requirementId) {
        return jdbcClient.sql("""
                        SELECT i.issue_no, d.decided_at, d.reason
                        FROM decision_changes dc
                        JOIN decisions d ON d.decision_id = dc.decision_id
                        JOIN issues i ON i.issue_id = d.issue_id
                        WHERE dc.requirement_id = :id AND d.result = 'APPROVED'
                        ORDER BY d.decided_at DESC LIMIT 1
                        """)
                .param("id", requirementId)
                .query((rs, rowNum) -> new DecisionRow(rs.getInt("issue_no"),
                        rs.getTimestamp("decided_at").toLocalDateTime().toLocalDate(), rs.getString("reason")))
                .optional();
    }

    public List<Long> openIssueIds(Long requirementId) {
        return jdbcClient.sql("""
                        SELECT i.issue_id FROM issue_requirements ir JOIN issues i ON i.issue_id = ir.issue_id
                        WHERE ir.requirement_id = :id AND i.status IN %s ORDER BY i.issue_no
                        """.formatted(OPEN_STATUSES))
                .param("id", requirementId)
                .query(Long.class)
                .list();
    }

    private static List<String> fields(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        return Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
    }
}
