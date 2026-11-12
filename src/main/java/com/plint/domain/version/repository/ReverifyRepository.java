package com.plint.domain.version.repository;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 재검사 대상 찾기 (#37)
 */
@Repository
@RequiredArgsConstructor
public class ReverifyRepository {

    private final JdbcClient jdbcClient;

    /**
     * 앞 버전에 없거나 문장이 달라진 이 버전의 문장
     */
    public List<Long> changedRevisions(Long versionId, Long previousVersionId) {
        return jdbcClient.sql("""
                        SELECT cur.requirement_revision_id FROM requirement_revisions cur
                        LEFT JOIN requirement_revisions prev
                          ON prev.requirement_id = cur.requirement_id AND prev.document_version_id = :previousId
                        WHERE cur.document_version_id = :versionId AND (prev.requirement_revision_id IS NULL OR prev.text <> cur.text)
                        ORDER BY cur.requirement_revision_id
                        """)
                .param("versionId", versionId)
                .param("previousId", previousVersionId)
                .query(Long.class)
                .list();
    }

    public record MaybeResolved(Long issueId, Long teamId, Long projectId, int issueNo, String title, Long assigneeId) {
    }

    /**
     * 바뀐 요구사항이 걸린 열린 충돌 이슈 중, 이번 재검사에서 두 요구사항을 다시 판정해 충돌이 아니라고 나온 것
     */
    public List<MaybeResolved> maybeResolved(Long versionId) {
        return jdbcClient.sql("""
                        SELECT DISTINCT i.issue_id, p.team_id, i.project_id, i.issue_no, i.title, i.assignee_id
                        FROM conflict_candidates c
                        JOIN requirement_revisions ra ON ra.requirement_revision_id = c.revision_a_id
                        JOIN requirement_revisions rb ON rb.requirement_revision_id = c.revision_b_id
                        JOIN issue_requirements xa ON xa.requirement_id = ra.requirement_id
                        JOIN issue_requirements xb ON xb.requirement_id = rb.requirement_id AND xb.issue_id = xa.issue_id
                        JOIN issues i ON i.issue_id = xa.issue_id
                        JOIN projects p ON p.project_id = i.project_id
                        WHERE c.document_version_id = :versionId AND c.verdict = 'NONE'
                          AND i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')
                          AND i.detect_type IN ('CONTRADICTION', 'NUMERIC', 'PRIORITY', 'AMBIGUOUS')
                          AND i.assignee_id IS NOT NULL
                        ORDER BY i.issue_id
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new MaybeResolved(rs.getLong("issue_id"), rs.getLong("team_id"),
                        rs.getLong("project_id"), rs.getInt("issue_no"), rs.getString("title"),
                        rs.getLong("assignee_id")))
                .list();
    }

    public Long teamOf(Long projectId) {
        return jdbcClient.sql("SELECT team_id FROM projects WHERE project_id = :id")
                .param("id", projectId)
                .query(Long.class)
                .single();
    }
}
