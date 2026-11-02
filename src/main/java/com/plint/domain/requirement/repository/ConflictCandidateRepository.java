package com.plint.domain.requirement.repository;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 충돌 후보 쌍 찾기 · 저장 (#22). 같은 버전의 요구사항 문장 임베딩을 서로 비교해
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
}
