package com.plint.domain.requirement.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 원문에서 요구사항 추가 · 사전 충돌 검사 · 되돌리기 (REQ-04 ~ 06)
 */
@Repository
@RequiredArgsConstructor
public class RequirementAddRepository {

    public static final double MIN_SIMILARITY = 0.5;
    public static final int NEARBY_LIMIT = 5;

    private final JdbcClient jdbcClient;

    public record Nearby(Long requirementId, int reqNo, String section, String text) {

        public String label() {
            return "R-%02d".formatted(reqNo);
        }
    }

    /**
     * @param createdVia AI / MANUAL
     */
    public record Added(Long requirementId, Long projectId, Long teamId, int reqNo, String createdVia,
                        OffsetDateTime createdAt) {
    }

    /**
     * 프로젝트의 최신 버전
     */
    public record Latest(Long versionId, int major, int minor, String source, String status, OffsetDateTime createdAt) {
    }

    /**
     * 버전의 지워지지 않은 요구사항 중 문장이 가까운 것 (유사도 0.5 이상, 가까운 순 5개)
     */
    public List<Nearby> nearby(Long versionId, String embedding) {
        return jdbcClient.sql("""
                        SELECT r.requirement_id, r.req_no, rr.section_title, rr.text FROM requirement_revisions rr
                        JOIN requirements r ON r.requirement_id = rr.requirement_id
                        WHERE rr.document_version_id = :versionId AND rr.embedding IS NOT NULL
                          AND r.deleted_in_version_id IS NULL
                          AND 1 - (rr.embedding <=> CAST(:embedding AS vector)) >= :min
                        ORDER BY rr.embedding <=> CAST(:embedding AS vector) LIMIT :limit
                        """)
                .param("versionId", versionId)
                .param("embedding", embedding)
                .param("min", MIN_SIMILARITY)
                .param("limit", NEARBY_LIMIT)
                .query((rs, rowNum) -> new Nearby(rs.getLong("requirement_id"), rs.getInt("req_no"),
                        rs.getString("section_title"), rs.getString("text")))
                .list();
    }

    public Optional<Latest> latest(Long projectId) {
        return jdbcClient.sql("""
                        SELECT document_version_id, major, minor, source, status, created_at FROM document_versions
                        WHERE project_id = :projectId ORDER BY major DESC, minor DESC LIMIT 1
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new Latest(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getString(4),
                        rs.getString(5), rs.getObject(6, OffsetDateTime.class)))
                .optional();
    }

    /**
     * 이 버전에 걸린 태스크 갱신안이 적용 · 처리된 적이 있는지 (그러면 그 버전에 요구사항을 더 넣지 않음)
     */
    public boolean hasHandledTaskUpdate(Long versionId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM task_update_batches b
                                       WHERE b.trigger_version_id = :versionId
                                         AND (b.status <> 'PENDING' OR EXISTS (
                                             SELECT 1 FROM task_update_items i
                                             WHERE i.task_update_batch_id = b.task_update_batch_id
                                               AND i.status <> 'PENDING')))
                        """)
                .param("versionId", versionId)
                .query(Boolean.class)
                .single();
    }

    /**
     * 이 버전으로 만든 적용 전 태스크 갱신안을 지움 (요구사항을 더하거나 되돌린 뒤 다시 만듦)
     */
    public void deletePendingTaskUpdates(Long versionId) {
        jdbcClient.sql("DELETE FROM task_update_batches WHERE trigger_version_id = :versionId AND status = 'PENDING'")
                .param("versionId", versionId)
                .update();
    }

    public String sectionPath(Long versionId, int offset) {
        return jdbcClient.sql("""
                        SELECT section_path FROM document_chunks
                        WHERE document_version_id = :versionId AND start_offset <= :offset AND end_offset > :offset
                        ORDER BY seq LIMIT 1
                        """)
                .param("versionId", versionId)
                .param("offset", offset)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    public Long insert(Long projectId, List<String> fields, String reason) {
        return jdbcClient.sql("""
                        INSERT INTO requirements (project_id, req_no, fields, priority_confirmed, created_via, add_reason,
                                                  created_at)
                        VALUES (:projectId,
                                (SELECT COALESCE(MAX(req_no), 0) + 1 FROM requirements WHERE project_id = :projectId),
                                CAST(:fields AS text[]), false, 'MANUAL', :reason, now())
                        RETURNING requirement_id
                        """)
                .param("projectId", projectId)
                .param("fields", fields.toArray(String[]::new))
                .param("reason", reason)
                .query(Long.class)
                .single();
    }

    public void insertRevision(Long requirementId, Long versionId, String section, String text, int start, int end,
                               String embedding) {
        jdbcClient.sql("""
                        INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text,
                                                           start_offset, end_offset, embedding, created_at)
                        VALUES (:requirementId, :versionId, :section, :text, :start, :end, CAST(:embedding AS vector), now())
                        """)
                .param("requirementId", requirementId)
                .param("versionId", versionId)
                .param("section", section)
                .param("text", text)
                .param("start", start)
                .param("end", end)
                .param("embedding", embedding)
                .update();
    }

    public Optional<Added> find(Long requirementId) {
        return jdbcClient.sql("""
                        SELECT r.requirement_id, r.project_id, p.team_id, r.req_no, r.created_via, r.created_at
                        FROM requirements r JOIN projects p ON p.project_id = r.project_id
                        WHERE r.requirement_id = :id
                        """)
                .param("id", requirementId)
                .query((rs, rowNum) -> new Added(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4),
                        rs.getString(5), rs.getObject(6, OffsetDateTime.class)))
                .optional();
    }

    /**
     * 요구사항이 처음 문장을 가진 버전
     */
    public Long firstVersion(Long requirementId) {
        return jdbcClient.sql("""
                        SELECT rr.document_version_id FROM requirement_revisions rr
                        JOIN document_versions v ON v.document_version_id = rr.document_version_id
                        WHERE rr.requirement_id = :id ORDER BY v.major, v.minor LIMIT 1
                        """)
                .param("id", requirementId)
                .query(Long.class)
                .single();
    }

    /**
     * 되돌리기: 요구사항과 그 문장을 지움 (추가하고 몇 초 안이라 다른 곳에서 가리키지 않음)
     */
    public void delete(Long requirementId) {
        jdbcClient.sql("DELETE FROM task_update_items WHERE requirement_id = :id").param("id", requirementId).update();
        jdbcClient.sql("DELETE FROM requirement_revisions WHERE requirement_id = :id").param("id", requirementId).update();
        jdbcClient.sql("DELETE FROM requirements WHERE requirement_id = :id").param("id", requirementId).update();
    }

    /**
     * 이 버전에서 원문 추가로 처음 생긴 요구사항 수
     */
    public int addedIn(Long versionId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM requirement_revisions rr
                        JOIN requirements r ON r.requirement_id = rr.requirement_id
                        JOIN document_versions v ON v.document_version_id = rr.document_version_id
                        WHERE rr.document_version_id = :versionId AND r.created_via = 'MANUAL'
                          AND NOT EXISTS (SELECT 1 FROM requirement_revisions older
                                          JOIN document_versions ov ON ov.document_version_id = older.document_version_id
                                          WHERE older.requirement_id = r.requirement_id
                                            AND (ov.major, ov.minor) < (v.major, v.minor))
                        """)
                .param("versionId", versionId)
                .query(Integer.class)
                .single();
    }

    /**
     * 원문 추가로만 생긴 버전을 통째로 지움 (되돌려서 더한 요구사항이 하나도 없을 때)
     */
    public void deleteVersion(Long versionId) {
        deletePendingTaskUpdates(versionId);
        jdbcClient.sql("DELETE FROM requirement_revisions WHERE document_version_id = :id").param("id", versionId).update();
        jdbcClient.sql("DELETE FROM document_sentences WHERE document_version_id = :id").param("id", versionId).update();
        jdbcClient.sql("DELETE FROM document_chunks WHERE document_version_id = :id").param("id", versionId).update();
        jdbcClient.sql("DELETE FROM document_versions WHERE document_version_id = :id").param("id", versionId).update();
    }
}
