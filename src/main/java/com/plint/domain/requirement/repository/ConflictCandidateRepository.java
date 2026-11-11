package com.plint.domain.requirement.repository;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.document.repository.DocumentChunkRepository.StoredSentence;

/**
 * 충돌 후보 쌍 찾기 · 저장 (#22), 판정 결과 저장 (#23). 같은 버전의 요구사항 문장 임베딩을 서로 비교해
 * 요구사항마다 가장 비슷한 neighbors개 중 유사도가 기준 이상인 쌍을, 유사도 높은 순으로 maxPairs개까지
 */
@Repository
public class ConflictCandidateRepository {

    private final JdbcClient jdbcClient;
    private final int neighbors;
    private final double minSimilarity;
    private final int maxPairs;

    public ConflictCandidateRepository(JdbcClient jdbcClient,
                                       @Value("${ai.conflict.neighbors:3}") int neighbors,
                                       @Value("${ai.conflict.min-similarity:0.55}") double minSimilarity,
                                       @Value("${ai.conflict.max-pairs:120}") int maxPairs) {
        this.jdbcClient = jdbcClient;
        this.neighbors = neighbors;
        this.minSimilarity = minSimilarity;
        this.maxPairs = maxPairs;
    }

    public record Candidate(Long revisionAId, Long revisionBId, BigDecimal similarity) {
    }

    /**
     * 다시 시도할 때 앞선 후보가 남지 않게 지우고 새로 찾아 저장. 한 버전 안 요구사항 수는 많지 않아
     * 인덱스(근사) 대신 전부 비교해 정확한 이웃을 구함
     *
     * @return 저장한 쌍 수
     */
    public int replace(Long versionId) {
        jdbcClient.sql("DELETE FROM conflict_candidates WHERE document_version_id = :versionId")
                .param("versionId", versionId).update();
        return jdbcClient.sql("""
                        INSERT INTO conflict_candidates (document_version_id, revision_a_id, revision_b_id, similarity, created_at)
                        WITH pairs AS (
                            SELECT a.requirement_revision_id AS a_id, b.requirement_revision_id AS b_id,
                                   1 - (a.embedding <=> b.embedding) AS similarity
                            FROM requirement_revisions a
                            JOIN requirement_revisions b
                              ON b.document_version_id = a.document_version_id
                             AND b.requirement_revision_id <> a.requirement_revision_id
                             AND b.embedding IS NOT NULL
                            WHERE a.document_version_id = :versionId AND a.embedding IS NOT NULL
                        ), ranked AS (
                            SELECT a_id, b_id, similarity,
                                   row_number() OVER (PARTITION BY a_id ORDER BY similarity DESC, b_id) AS nth
                            FROM pairs
                        ), chosen AS (
                            SELECT LEAST(a_id, b_id) AS a_id, GREATEST(a_id, b_id) AS b_id, MAX(similarity) AS similarity
                            FROM ranked
                            WHERE nth <= :neighbors AND similarity >= :minSimilarity
                            GROUP BY LEAST(a_id, b_id), GREATEST(a_id, b_id)
                        )
                        SELECT :versionId, a_id, b_id, ROUND(similarity::numeric, 3), now()
                        FROM chosen
                        ORDER BY similarity DESC, a_id, b_id
                        LIMIT :maxPairs
                        """)
                .param("versionId", versionId)
                .param("neighbors", neighbors)
                .param("minSimilarity", minSimilarity)
                .param("maxPairs", maxPairs)
                .update();
    }

    /**
     * 재검사(새 버전 · 결정 반영 뒤): 바뀐 문장이 한쪽이라도 들어간 쌍만 후보로.
     * 이웃 기준으로 고른 쌍에 더해, 바뀐 요구사항이 걸린 열린 충돌 이슈의 쌍도 다시 판정하도록 넣음 (풀렸는지 확인용)
     *
     * @param changedRevisionIds 이 버전에서 바뀌었거나 새로 생긴 문장
     * @return 저장한 쌍 수
     */
    public int replaceForChanged(Long versionId, List<Long> changedRevisionIds) {
        jdbcClient.sql("DELETE FROM conflict_candidates WHERE document_version_id = :versionId")
                .param("versionId", versionId).update();
        if (changedRevisionIds.isEmpty()) {
            return 0;
        }
        return jdbcClient.sql("""
                        INSERT INTO conflict_candidates (document_version_id, revision_a_id, revision_b_id, similarity, created_at)
                        WITH pairs AS (
                            SELECT a.requirement_revision_id AS a_id, b.requirement_revision_id AS b_id,
                                   1 - (a.embedding <=> b.embedding) AS similarity
                            FROM requirement_revisions a
                            JOIN requirement_revisions b
                              ON b.document_version_id = a.document_version_id
                             AND b.requirement_revision_id <> a.requirement_revision_id
                             AND b.embedding IS NOT NULL
                            WHERE a.document_version_id = :versionId AND a.embedding IS NOT NULL
                              AND (a.requirement_revision_id IN (:changed) OR b.requirement_revision_id IN (:changed))
                        ), ranked AS (
                            SELECT a_id, b_id, similarity,
                                   row_number() OVER (PARTITION BY a_id ORDER BY similarity DESC, b_id) AS nth
                            FROM pairs
                        ), chosen AS (
                            SELECT LEAST(a_id, b_id) AS a_id, GREATEST(a_id, b_id) AS b_id, MAX(similarity) AS similarity
                            FROM ranked
                            WHERE nth <= :neighbors AND similarity >= :minSimilarity
                            GROUP BY LEAST(a_id, b_id), GREATEST(a_id, b_id)
                            ORDER BY MAX(similarity) DESC
                            LIMIT :maxPairs
                        ), issue_pairs AS (
                            SELECT LEAST(ra.requirement_revision_id, rb.requirement_revision_id) AS a_id,
                                   GREATEST(ra.requirement_revision_id, rb.requirement_revision_id) AS b_id,
                                   COALESCE(1 - (ra.embedding <=> rb.embedding), 0) AS similarity
                            FROM issues i
                            JOIN issue_requirements xa ON xa.issue_id = i.issue_id
                            JOIN issue_requirements xb ON xb.issue_id = i.issue_id AND xb.requirement_id > xa.requirement_id
                            JOIN requirement_revisions ra
                              ON ra.requirement_id = xa.requirement_id AND ra.document_version_id = :versionId
                            JOIN requirement_revisions rb
                              ON rb.requirement_id = xb.requirement_id AND rb.document_version_id = :versionId
                            WHERE i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')
                              AND i.detect_type IN ('CONTRADICTION', 'NUMERIC', 'PRIORITY', 'AMBIGUOUS')
                              AND (ra.requirement_revision_id IN (:changed) OR rb.requirement_revision_id IN (:changed))
                        ), merged AS (
                            SELECT a_id, b_id, MAX(similarity) AS similarity
                            FROM (SELECT * FROM chosen UNION ALL SELECT * FROM issue_pairs) all_pairs
                            GROUP BY a_id, b_id
                        )
                        SELECT :versionId, a_id, b_id, ROUND(GREATEST(similarity, 0)::numeric, 3), now()
                        FROM merged
                        """)
                .param("versionId", versionId)
                .param("changed", changedRevisionIds)
                .param("neighbors", neighbors)
                .param("minSimilarity", minSimilarity)
                .param("maxPairs", maxPairs)
                .update();
    }

    /**
     * 충돌로 판정된 쌍 중 같은 두 요구사항을 이미 다루는 열린 충돌 이슈가 있으면 그 이슈에 잇고 새로 만들지 않음
     * (팀 규칙 · 직접 올린 이슈는 다른 문제라 잇지 않음)
     */
    public void linkExistingIssues(Long versionId) {
        jdbcClient.sql("""
                        UPDATE conflict_candidates c
                        SET issue_id = (
                            SELECT i.issue_id FROM issues i
                            JOIN issue_requirements xa ON xa.issue_id = i.issue_id
                            JOIN issue_requirements xb ON xb.issue_id = i.issue_id
                            JOIN requirement_revisions ra ON ra.requirement_revision_id = c.revision_a_id
                            JOIN requirement_revisions rb ON rb.requirement_revision_id = c.revision_b_id
                            WHERE xa.requirement_id = ra.requirement_id AND xb.requirement_id = rb.requirement_id
                              AND i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')
                              AND i.detect_type IN ('CONTRADICTION', 'NUMERIC', 'PRIORITY', 'AMBIGUOUS')
                            ORDER BY i.issue_id LIMIT 1)
                        WHERE c.document_version_id = :versionId AND c.verdict IS NOT NULL AND c.verdict <> 'NONE'
                          AND c.issue_id IS NULL
                        """)
                .param("versionId", versionId)
                .update();
    }

    public List<Candidate> findByVersion(Long versionId) {
        return jdbcClient.sql("""
                        SELECT revision_a_id, revision_b_id, similarity FROM conflict_candidates
                        WHERE document_version_id = :versionId ORDER BY similarity DESC, revision_a_id, revision_b_id
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new Candidate(rs.getLong("revision_a_id"), rs.getLong("revision_b_id"),
                        rs.getBigDecimal("similarity")))
                .list();
    }

    /**
     * 판정에 보낼 요구사항 한쪽: 문장 · 섹션 · 우선순위(AI 추천) · 근거 원문 문장
     */
    public record Side(Long revisionId, String text, String sectionTitle, String priority,
                       List<StoredSentence> sentences) {
    }

    public record Pair(Long candidateId, Side a, Side b) {
    }

    /**
     * @param verdict   CONTRADICTION / NUMERIC / PRIORITY / AMBIGUOUS / NONE
     * @param severity  HIGH / MEDIUM / LOW (NONE이면 null)
     * @param title     이슈 제목 ("A 요약 ↔ B 요약", NONE이면 null)
     * @param sentences 충돌 근거 문장 번호
     */
    public record Judgment(Long candidateId, String verdict, String severity, String title, String reason,
                           List<Integer> sentences) {
    }

    /**
     * 판정할 쌍과 양쪽 요구사항. 근거 원문은 요구사항 위치(start ~ end) 안에 있는 문장
     */
    public List<Pair> findPairs(Long versionId) {
        record Row(long id, String text, String sectionTitle, String priority, Integer start, Integer end) {
        }
        List<Row> rows = jdbcClient.sql("""
                        SELECT rr.requirement_revision_id, rr.text, rr.section_title, r.priority, rr.start_offset, rr.end_offset
                        FROM requirement_revisions rr JOIN requirements r ON r.requirement_id = rr.requirement_id
                        WHERE rr.requirement_revision_id IN (
                            SELECT revision_a_id FROM conflict_candidates WHERE document_version_id = :versionId
                            UNION SELECT revision_b_id FROM conflict_candidates WHERE document_version_id = :versionId)
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new Row(rs.getLong("requirement_revision_id"), rs.getString("text"),
                        rs.getString("section_title"), rs.getString("priority"),
                        (Integer) rs.getObject("start_offset"), (Integer) rs.getObject("end_offset")))
                .list();
        Map<Long, Side> sides = new LinkedHashMap<>();
        for (Row row : rows) {
            sides.put(row.id(), new Side(row.id(), row.text(), row.sectionTitle(), row.priority(),
                    sentences(versionId, row.start(), row.end())));
        }
        return jdbcClient.sql("""
                        SELECT conflict_candidate_id, revision_a_id, revision_b_id FROM conflict_candidates
                        WHERE document_version_id = :versionId ORDER BY similarity DESC, revision_a_id, revision_b_id
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new Pair(rs.getLong("conflict_candidate_id"),
                        sides.get(rs.getLong("revision_a_id")), sides.get(rs.getLong("revision_b_id"))))
                .list();
    }

    private List<StoredSentence> sentences(Long versionId, Integer start, Integer end) {
        if (start == null || end == null) {
            return List.of();
        }
        return new ArrayList<>(jdbcClient.sql("""
                        SELECT seq, text, start_offset, end_offset FROM document_sentences
                        WHERE document_version_id = :versionId AND start_offset >= :start AND end_offset <= :end
                        ORDER BY seq
                        """)
                .param("versionId", versionId)
                .param("start", start)
                .param("end", end)
                .query((rs, rowNum) -> new StoredSentence(rs.getInt("seq"), rs.getString("text"),
                        rs.getInt("start_offset"), rs.getInt("end_offset")))
                .list());
    }

    public void saveJudgments(List<Judgment> judgments) {
        for (Judgment judgment : judgments) {
            jdbcClient.sql("""
                            UPDATE conflict_candidates
                            SET verdict = :verdict, severity = :severity, title = :title, reason = :reason,
                                evidence_sentences = :sentences, judged_at = now()
                            WHERE conflict_candidate_id = :id
                            """)
                    .param("verdict", judgment.verdict())
                    .param("severity", judgment.severity())
                    .param("title", judgment.title())
                    .param("reason", judgment.reason())
                    .param("sentences", judgment.sentences().toArray(Integer[]::new))
                    .param("id", judgment.candidateId())
                    .update();
        }
    }

    /**
     * 이슈로 만들 충돌: 두 요구사항 id와 분야(합침). 심각도 높은 순, 같으면 문서 순서
     */
    public record Conflict(Long candidateId, String verdict, String severity, String title, String reason,
                           List<Long> requirementIds, Set<String> fields) {
    }

    /**
     * 충돌로 판정됐고 아직 이슈가 없는 쌍
     */
    public List<Conflict> findConflictsWithoutIssue(Long versionId) {
        return jdbcClient.sql("""
                        SELECT c.conflict_candidate_id, c.verdict, c.severity, c.title, c.reason,
                               ra.requirement_id AS requirement_a, rb.requirement_id AS requirement_b,
                               COALESCE(qa.fields, '{}') || COALESCE(qb.fields, '{}') AS fields
                        FROM conflict_candidates c
                        JOIN requirement_revisions ra ON ra.requirement_revision_id = c.revision_a_id
                        JOIN requirement_revisions rb ON rb.requirement_revision_id = c.revision_b_id
                        JOIN requirements qa ON qa.requirement_id = ra.requirement_id
                        JOIN requirements qb ON qb.requirement_id = rb.requirement_id
                        WHERE c.document_version_id = :versionId AND c.verdict <> 'NONE' AND c.issue_id IS NULL
                        ORDER BY CASE c.severity WHEN 'HIGH' THEN 0 WHEN 'MEDIUM' THEN 1 ELSE 2 END,
                                 LEAST(ra.start_offset, rb.start_offset) NULLS LAST, c.conflict_candidate_id
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new Conflict(rs.getLong("conflict_candidate_id"), rs.getString("verdict"),
                        rs.getString("severity"), rs.getString("title"), rs.getString("reason"),
                        List.of(rs.getLong("requirement_a"), rs.getLong("requirement_b")),
                        fields(rs.getArray("fields"))))
                .list();
    }

    public void linkIssue(Long candidateId, Long issueId) {
        jdbcClient.sql("UPDATE conflict_candidates SET issue_id = :issueId WHERE conflict_candidate_id = :id")
                .param("issueId", issueId)
                .param("id", candidateId)
                .update();
    }

    private static Set<String> fields(java.sql.Array array) throws SQLException {
        if (array == null) {
            return Set.of();
        }
        return new LinkedHashSet<>(Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList());
    }
}
