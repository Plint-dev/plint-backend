package com.plint.domain.teamrule.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 규칙 재검사 (RULE_RECHECK): 규칙 문장과 가까운 요구사항 찾기 · 이미 만든 위반 이슈 확인
 */
@Repository
@RequiredArgsConstructor
public class RuleCheckRepository {

    private final JdbcClient jdbcClient;

    /**
     * @param similarity 규칙 문장과의 코사인 유사도 (1에 가까울수록 비슷)
     */
    public record Candidate(Long requirementId, int reqNo, List<String> fields, String priority, String text,
                            String sectionTitle, double similarity) {
    }

    /**
     * 프로젝트 최신 버전 (분석이 끝났을 때만)
     */
    public Optional<Long> latestReadyVersion(Long projectId) {
        return jdbcClient.sql("""
                        SELECT document_version_id, status FROM document_versions WHERE project_id = :projectId
                        ORDER BY major DESC, minor DESC LIMIT 1
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new Object[]{rs.getLong("document_version_id"), rs.getString("status")})
                .list().stream()
                .filter(row -> "READY".equals(row[1]))
                .map(row -> (Long) row[0])
                .findFirst();
    }

    /**
     * 이 버전 요구사항 중 규칙 문장과 가까운 순으로 limit개, 유사도 minSimilarity 이상만 (임베딩 없는 문장 · 삭제된 요구사항 제외)
     */
    public List<Candidate> nearest(Long versionId, String ruleVector, int limit, double minSimilarity) {
        return jdbcClient.sql("""
                        SELECT r.requirement_id, r.req_no, r.fields, r.priority, rr.text, rr.section_title,
                               1 - (rr.embedding <=> CAST(:vector AS vector)) AS similarity
                        FROM requirement_revisions rr JOIN requirements r ON r.requirement_id = rr.requirement_id
                        WHERE rr.document_version_id = :versionId AND rr.embedding IS NOT NULL
                          AND r.deleted_in_version_id IS NULL
                        ORDER BY rr.embedding <=> CAST(:vector AS vector), r.req_no
                        LIMIT :limit
                        """)
                .param("vector", ruleVector)
                .param("versionId", versionId)
                .param("limit", limit)
                .query((rs, rowNum) -> new Candidate(rs.getLong("requirement_id"), rs.getInt("req_no"),
                        strings(rs.getArray("fields")), rs.getString("priority"), rs.getString("text"),
                        rs.getString("section_title"), rs.getDouble("similarity")))
                .list().stream()
                .filter(candidate -> candidate.similarity() >= minSimilarity)
                .toList();
    }

    /**
     * 이 규칙 · 요구사항으로 이미 열려 있는 위반 이슈가 있는지 (같은 위반을 두 번 만들지 않게)
     */
    public boolean hasOpenViolation(Long ruleId, Long requirementId) {
        return !jdbcClient.sql("""
                        SELECT 1 FROM issues i JOIN issue_requirements ir ON ir.issue_id = i.issue_id
                        WHERE i.team_rule_id = :ruleId AND ir.requirement_id = :requirementId
                          AND i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')
                        """)
                .param("ruleId", ruleId)
                .param("requirementId", requirementId)
                .query(Integer.class)
                .list().isEmpty();
    }

    public void linkRule(Long issueId, Long ruleId) {
        jdbcClient.sql("UPDATE issues SET team_rule_id = :ruleId WHERE issue_id = :issueId")
                .param("ruleId", ruleId)
                .param("issueId", issueId)
                .update();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
