package com.plint.domain.version.repository;

import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.requirement.repository.RequirementWriteRepository;

/**
 * 새 버전 매칭 저장 · 조회 (version_matches). 새 버전 문장(requirement_revisions)은 짝지은 요구사항 아래에 바로 저장하고,
 * 사람이 다르게 고르면 확인 완료 때 옮김
 */
@Repository
@RequiredArgsConstructor
public class VersionMatchRepository {

    private static final List<String> OPEN = List.of("DISCUSSION", "REQUESTING", "HELD");

    private final JdbcClient jdbcClient;

    /**
     * 바로 앞(번호가 더 낮은) 분석 완료 버전
     */
    public Optional<Long> previousReady(Long projectId, int major, int minor) {
        return jdbcClient.sql("""
                        SELECT document_version_id FROM document_versions
                        WHERE project_id = :projectId AND status = 'READY' AND (major, minor) < (:major, :minor)
                        ORDER BY major DESC, minor DESC LIMIT 1
                        """)
                .param("projectId", projectId)
                .param("major", major)
                .param("minor", minor)
                .query(Long.class)
                .optional();
    }

    public record Revision(Long revisionId, Long requirementId, int reqNo, String text, String sectionTitle,
                           Integer start, Integer end, float[] embedding) {
    }

    /**
     * 버전의 요구사항 문장 (임베딩 포함, 원문 순서)
     */
    public List<Revision> revisions(Long versionId) {
        return jdbcClient.sql("""
                        SELECT rr.requirement_revision_id, rr.requirement_id, r.req_no, rr.text, rr.section_title,
                               rr.start_offset, rr.end_offset, rr.embedding::text AS embedding
                        FROM requirement_revisions rr JOIN requirements r ON r.requirement_id = rr.requirement_id
                        WHERE rr.document_version_id = :versionId
                        ORDER BY rr.start_offset NULLS LAST, r.req_no
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new Revision(rs.getLong("requirement_revision_id"), rs.getLong("requirement_id"),
                        rs.getInt("req_no"), rs.getString("text"), rs.getString("section_title"),
                        (Integer) rs.getObject("start_offset"), (Integer) rs.getObject("end_offset"),
                        parseVector(rs.getString("embedding"))))
                .list();
    }

    /**
     * 안 바뀐 문단의 요구사항을 같은 번호 · 문장 · 벡터로 새 버전에 옮김
     *
     * @return 새 문장 id
     */
    public Long copyRevision(Long revisionId, Long toVersionId, Integer start, Integer end) {
        return jdbcClient.sql("""
                        INSERT INTO requirement_revisions
                            (requirement_id, document_version_id, section_title, text, start_offset, end_offset, embedding, created_at)
                        SELECT requirement_id, :toVersionId, section_title, text, :start, :end, embedding, now()
                        FROM requirement_revisions WHERE requirement_revision_id = :id
                        RETURNING requirement_revision_id
                        """)
                .param("toVersionId", toVersionId)
                .param("start", start)
                .param("end", end)
                .param("id", revisionId)
                .query(Long.class)
                .single();
    }

    /**
     * 새 요구사항 번호 (호출하는 쪽에서 프로젝트를 잠근 뒤)
     */
    public Long newRequirement(Long projectId, List<String> fields, String priority) {
        return jdbcClient.sql("""
                        INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                        SELECT :projectId, COALESCE(MAX(req_no), 0) + 1, :fields, :priority, false, 'AI', now()
                        FROM requirements WHERE project_id = :projectId
                        RETURNING requirement_id
                        """)
                .param("projectId", projectId)
                .param("fields", fields.toArray(String[]::new))
                .param("priority", priority)
                .query(Long.class)
                .single();
    }

    public Long insertRevision(Long requirementId, Long versionId, String sectionTitle, String text, int start,
                               int end, float[] embedding) {
        return jdbcClient.sql("""
                        INSERT INTO requirement_revisions
                            (requirement_id, document_version_id, section_title, text, start_offset, end_offset, embedding, created_at)
                        VALUES (:requirementId, :versionId, :sectionTitle, :text, :start, :end, CAST(:embedding AS vector), now())
                        RETURNING requirement_revision_id
                        """)
                .param("requirementId", requirementId)
                .param("versionId", versionId)
                .param("sectionTitle", sectionTitle)
                .param("text", text)
                .param("start", start)
                .param("end", end)
                .param("embedding", RequirementWriteRepository.vectorLiteral(embedding))
                .query(Long.class)
                .single();
    }

    /**
     * @param matchType SAME / MODIFIED / ADDED / DELETED
     * @param aiChoice  사람 확인 항목일 때 AI가 미리 고른 답 (SAME_EDITED / NEW)
     */
    public void insertMatch(Long toVersionId, Long oldRevisionId, Long newRevisionId, String matchType,
                            Double similarity, boolean needsReview, String aiChoice) {
        jdbcClient.sql("""
                        INSERT INTO version_matches
                            (to_version_id, old_revision_id, new_revision_id, match_type, similarity, needs_review, ai_choice, created_at)
                        VALUES (:toVersionId, :oldId, :newId, :matchType, :similarity, :needsReview, :aiChoice, now())
                        """)
                .param("toVersionId", toVersionId)
                .param("oldId", oldRevisionId)
                .param("newId", newRevisionId)
                .param("matchType", matchType)
                .param("similarity", similarity == null ? null : Math.round(similarity * 1000) / 1000.0)
                .param("needsReview", needsReview)
                .param("aiChoice", aiChoice)
                .update();
    }

    /**
     * @param label      옛 요구사항 번호 (새로 생긴 문장만 있으면 새 번호)
     * @param aiChoice   AI가 미리 고른 답 (사람 확인 항목만)
     * @param finalChoice 사람이 고른 답 (확인 전 null)
     */
    public record Item(Long matchId, int reqNo, String oldText, String newText, String matchType, Double similarity,
                       boolean needsReview, String aiChoice, String finalChoice, Long oldRequirementId,
                       Long newRevisionId, Long newRequirementId) {
    }

    public List<Item> items(Long versionId, boolean needsReviewOnly) {
        return jdbcClient.sql("""
                        SELECT m.version_match_id, COALESCE(qo.req_no, qn.req_no) AS req_no, ro.text AS old_text,
                               rn.text AS new_text, m.match_type, m.similarity, m.needs_review, m.ai_choice, m.final_choice,
                               ro.requirement_id AS old_requirement_id, m.new_revision_id, rn.requirement_id AS new_requirement_id
                        FROM version_matches m
                        LEFT JOIN requirement_revisions ro ON ro.requirement_revision_id = m.old_revision_id
                        LEFT JOIN requirements qo ON qo.requirement_id = ro.requirement_id
                        LEFT JOIN requirement_revisions rn ON rn.requirement_revision_id = m.new_revision_id
                        LEFT JOIN requirements qn ON qn.requirement_id = rn.requirement_id
                        WHERE m.to_version_id = :versionId AND (NOT :reviewOnly OR m.needs_review)
                        ORDER BY COALESCE(rn.start_offset, ro.start_offset) NULLS LAST, m.version_match_id
                        """)
                .param("versionId", versionId)
                .param("reviewOnly", needsReviewOnly)
                .query((rs, rowNum) -> new Item(rs.getLong("version_match_id"), rs.getInt("req_no"),
                        rs.getString("old_text"), rs.getString("new_text"), rs.getString("match_type"),
                        rs.getBigDecimal("similarity") == null ? null : rs.getBigDecimal("similarity").doubleValue(),
                        rs.getBoolean("needs_review"), rs.getString("ai_choice"), rs.getString("final_choice"),
                        (Long) rs.getObject("old_requirement_id"), (Long) rs.getObject("new_revision_id"),
                        (Long) rs.getObject("new_requirement_id")))
                .list();
    }

    /**
     * @return 이 매칭이 속한 새 버전 id
     */
    public Optional<Long> versionOf(Long matchId) {
        return jdbcClient.sql("SELECT to_version_id FROM version_matches WHERE version_match_id = :id AND needs_review")
                .param("id", matchId)
                .query(Long.class)
                .optional();
    }

    public void choose(Long matchId, String finalChoice) {
        jdbcClient.sql("UPDATE version_matches SET final_choice = :choice WHERE version_match_id = :id")
                .param("choice", finalChoice)
                .param("id", matchId)
                .update();
    }

    /**
     * 아직 고르지 않은 확인 항목을 AI가 미리 고른 답으로 정함
     *
     * @return 정한 항목 수
     */
    public int acceptAi(Long versionId) {
        return jdbcClient.sql("""
                        UPDATE version_matches SET final_choice = ai_choice
                        WHERE to_version_id = :versionId AND needs_review AND final_choice IS NULL AND ai_choice IS NOT NULL
                        """)
                .param("versionId", versionId)
                .update();
    }

    public int remaining(Long versionId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM version_matches
                        WHERE to_version_id = :versionId AND needs_review AND final_choice IS NULL
                        """)
                .param("versionId", versionId)
                .query(Integer.class)
                .single();
    }

    /**
     * 문장을 다른 요구사항 아래로 옮김 (사람이 AI와 다르게 고른 경우)
     */
    public void moveRevision(Long revisionId, Long requirementId) {
        jdbcClient.sql("UPDATE requirement_revisions SET requirement_id = :requirementId WHERE requirement_revision_id = :id")
                .param("requirementId", requirementId)
                .param("id", revisionId)
                .update();
    }

    /**
     * 매칭 중 새로 만들었다가 문장이 빠진 요구사항 (다른 버전 · 이슈에 쓰이지 않음)
     */
    public void deleteRequirement(Long requirementId) {
        jdbcClient.sql("DELETE FROM requirements WHERE requirement_id = :id").param("id", requirementId).update();
    }

    public record RequirementInfo(List<String> fields, String priority) {
    }

    public RequirementInfo requirementInfo(Long requirementId) {
        return jdbcClient.sql("SELECT fields, priority FROM requirements WHERE requirement_id = :id")
                .param("id", requirementId)
                .query((rs, rowNum) -> {
                    java.sql.Array array = rs.getArray("fields");
                    List<String> fields = array == null ? List.of()
                            : List.of((String[]) array.getArray());
                    return new RequirementInfo(fields, rs.getString("priority"));
                })
                .single();
    }

    /**
     * 새 버전에서 빠진 요구사항 표시
     */
    public void markDeleted(List<Long> requirementIds, Long versionId) {
        if (requirementIds.isEmpty()) {
            return;
        }
        jdbcClient.sql("""
                        UPDATE requirements SET deleted_in_version_id = :versionId
                        WHERE requirement_id IN (:ids) AND deleted_in_version_id IS NULL
                        """)
                .param("versionId", versionId)
                .param("ids", requirementIds)
                .update();
    }

    /**
     * 옛 요구사항이 새 요구사항으로 바뀌어(NEW) 더 이상 다룰 수 없는 열린 이슈를 닫음 (REQ_REPLACED)
     *
     * @return 닫은 이슈 수
     */
    public int closeReplacedIssues(List<Long> requirementIds) {
        return closeIssues(requirementIds, "REQ_REPLACED");
    }

    /**
     * 새 버전에서 빠진(DELETED) 요구사항이 걸린 열린 이슈를 닫음 (REQ_DELETED). 지운 문장은 결정할 수 없음
     *
     * @return 닫은 이슈 수
     */
    public int closeDeletedIssues(List<Long> requirementIds) {
        return closeIssues(requirementIds, "REQ_DELETED");
    }

    private int closeIssues(List<Long> requirementIds, String reason) {
        if (requirementIds.isEmpty()) {
            return 0;
        }
        return jdbcClient.sql("""
                        UPDATE issues SET status = 'CLOSED', close_reason = :reason, updated_at = now()
                        WHERE status IN (:open)
                          AND issue_id IN (SELECT issue_id FROM issue_requirements WHERE requirement_id IN (:ids))
                        """)
                .param("reason", reason)
                .param("open", OPEN)
                .param("ids", requirementIds)
                .update();
    }

    /**
     * 옛 문장만 있는(DELETED) 매칭의 요구사항
     */
    public List<Long> deletedRequirements(Long versionId) {
        return jdbcClient.sql("""
                        SELECT ro.requirement_id FROM version_matches m
                        JOIN requirement_revisions ro ON ro.requirement_revision_id = m.old_revision_id
                        WHERE m.to_version_id = :versionId AND m.match_type = 'DELETED'
                        """)
                .param("versionId", versionId)
                .query(Long.class)
                .list();
    }

    /**
     * AI가 확신을 갖고 "새로 생긴 문장"으로 본 짝의 옛 요구사항 (사람이 NEW를 고른 것과 같이 이슈를 닫음)
     */
    public List<Long> autoReplacedRequirements(Long versionId) {
        return jdbcClient.sql("""
                        SELECT ro.requirement_id FROM version_matches m
                        JOIN requirement_revisions ro ON ro.requirement_revision_id = m.old_revision_id
                        WHERE m.to_version_id = :versionId AND m.match_type = 'DELETED' AND m.ai_choice = 'NEW'
                          AND NOT m.needs_review
                        """)
                .param("versionId", versionId)
                .query(Long.class)
                .list();
    }

    // pgvector 글자 표현 "[0.1,0.2,...]" → float[]
    static float[] parseVector(String text) {
        if (text == null || text.length() < 2) {
            return null;
        }
        String body = text.substring(1, text.length() - 1);
        if (body.isBlank()) {
            return new float[0];
        }
        String[] parts = body.split(",");
        float[] vector = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            vector[i] = Float.parseFloat(parts[i]);
        }
        return vector;
    }
}
