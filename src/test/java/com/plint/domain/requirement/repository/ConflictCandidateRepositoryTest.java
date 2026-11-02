package com.plint.domain.requirement.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.requirement.repository.ConflictCandidateRepository.Candidate;

/**
 * 임베딩을 직접 넣어 후보 쌍 고르기 확인 (테스트가 끝나면 되돌림)
 */
@SpringBootTest
@Transactional
class ConflictCandidateRepositoryTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private ConflictCandidateRepository repository;

    private long projectId;
    private long versionId;
    private int reqNo;

    @BeforeEach
    void setUp() {
        long userId = jdbcTemplate.queryForObject("""
                INSERT INTO users (email, name, created_at, updated_at) VALUES ('candidate@candidate.test.plint', '후보', now(), now())
                RETURNING user_id
                """, Long.class);
        long teamId = jdbcTemplate.queryForObject(
                "INSERT INTO teams (name, created_at) VALUES ('후보팀', now()) RETURNING team_id", Long.class);
        projectId = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, '후보앱', now()) RETURNING project_id",
                Long.class, teamId);
        versionId = version(userId, 1);
    }

    @Test
    void 같은_버전에서_가까운_쌍만_유사도_높은_순으로_저장한다() {
        long a = revision(versionId, 1, 0);
        long b = revision(versionId, 0.9, 0.1);
        long c = revision(versionId, 0, 1);
        long d = revision(versionId, 0.2, 0.8);

        assertThat(repository.replace(versionId)).isEqualTo(2);

        List<Candidate> candidates = repository.findByVersion(versionId);
        assertThat(candidates).extracting(Candidate::revisionAId, Candidate::revisionBId)
                .containsExactly(tuple(a, b), tuple(c, d));
        assertThat(candidates.get(0).similarity()).isEqualByComparingTo(new BigDecimal("0.994"));
        assertThat(candidates.get(1).similarity()).isEqualByComparingTo(new BigDecimal("0.970"));
    }

    @Test
    void 다른_버전과_임베딩이_없는_요구사항은_비교하지_않는다() {
        revision(versionId, 1, 0);
        revisionWithoutEmbedding(versionId);
        long otherVersion = version(jdbcTemplate.queryForObject(
                "SELECT created_by FROM document_versions WHERE document_version_id = ?", Long.class, versionId), 2);
        revision(otherVersion, 1, 0);

        assertThat(repository.replace(versionId)).isZero();
    }

    @Test
    void 다시_찾으면_앞선_후보를_지우고_새로_저장한다() {
        revision(versionId, 1, 0);
        revision(versionId, 0.9, 0.1);

        repository.replace(versionId);
        repository.replace(versionId);

        assertThat(repository.findByVersion(versionId)).hasSize(1);
    }

    @Test
    void 이웃_수와_최대_쌍_수를_지킨다() {
        // 거의 같은 방향 4개 → 모든 쌍이 기준 이상
        revision(versionId, 1, 0);
        revision(versionId, 0.99, 0.01);
        revision(versionId, 0.98, 0.02);
        revision(versionId, 0.97, 0.03);

        assertThat(new ConflictCandidateRepository(jdbcClient, 3, 0.55, 120).replace(versionId)).isEqualTo(6);
        // 이웃 1개씩이면 각자 가장 가까운 하나와만 → 1-2, 2-3, 3-4
        assertThat(new ConflictCandidateRepository(jdbcClient, 1, 0.55, 120).replace(versionId)).isEqualTo(3);
        assertThat(new ConflictCandidateRepository(jdbcClient, 3, 0.55, 2).replace(versionId)).isEqualTo(2);
    }

    private long version(long userId, int major) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, ?, 0, 'PASTE', '{"type": "doc", "content": []}', 'ANALYZING', ?, now())
                RETURNING document_version_id
                """, Long.class, projectId, major, userId);
    }

    private long revision(long version, double x, double y) {
        return insertRevision(version, vector(x, y));
    }

    private long revisionWithoutEmbedding(long version) {
        return insertRevision(version, null);
    }

    private long insertRevision(long version, String embedding) {
        long requirementId = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, priority_confirmed, created_via, created_at)
                VALUES (?, ?, false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId, ++reqNo);
        return jdbcTemplate.queryForObject("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, text, embedding, created_at)
                VALUES (?, ?, '요구사항', CAST(? AS vector), now()) RETURNING requirement_revision_id
                """, Long.class, requirementId, version, embedding);
    }

    // 앞 두 칸만 쓰는 1536차원 벡터
    private static String vector(double x, double y) {
        StringBuilder vector = new StringBuilder("[").append(x).append(',').append(y);
        for (int i = 2; i < 1536; i++) {
            vector.append(",0");
        }
        return vector.append(']').toString();
    }
}
