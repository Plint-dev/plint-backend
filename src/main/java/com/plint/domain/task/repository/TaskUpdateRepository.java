package com.plint.domain.task.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 태스크 갱신안 묶음(task_update_batches) · 항목(task_update_items) 저장
 */
@Repository
@RequiredArgsConstructor
public class TaskUpdateRepository {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    /**
     * 요구사항 문장이 바뀐 내용. before가 null이면 새 요구사항, after가 null이면 빠진 요구사항
     */
    public record ChangedRequirement(Long requirementId, int reqNo, String priority, String before, String after) {
    }

    public record TaskInfo(Long taskId, int taskNo, Integer subNo, Long requirementId, String title, String description,
                           String status, String role) {

        public String label() {
            return TaskRepository.label(taskNo, subNo);
        }
    }

    /**
     * @param proposed 바꿀 값 (ADD: 제목 · 내용 · 직무 · 예상 일수 · 담당자 · 기간, MODIFY: 제목 · 내용 · 바꾸기 전, DELETE: 이유)
     */
    public record NewItem(String changeType, Long requirementId, Long taskId, Map<String, Object> proposed) {
    }

    public Long createBatch(Long projectId, String triggerType, Long versionId) {
        return jdbcClient.sql("""
                        INSERT INTO task_update_batches (project_id, trigger_type, status, created_at, trigger_version_id)
                        VALUES (:projectId, :trigger, 'PENDING', now(), :versionId) RETURNING task_update_batch_id
                        """)
                .param("projectId", projectId)
                .param("trigger", triggerType)
                .param("versionId", versionId)
                .query(Long.class)
                .single();
    }

    public void deleteBatch(Long batchId) {
        jdbcClient.sql("DELETE FROM task_update_batches WHERE task_update_batch_id = :id").param("id", batchId).update();
    }

    public void insertItems(Long batchId, List<NewItem> items) {
        for (NewItem item : items) {
            jdbcClient.sql("""
                            INSERT INTO task_update_items (task_update_batch_id, change_type, requirement_id, task_id,
                                                           proposed, status)
                            VALUES (:batchId, :changeType, :requirementId, :taskId, CAST(:proposed AS jsonb), 'PENDING')
                            """)
                    .param("batchId", batchId)
                    .param("changeType", item.changeType())
                    .param("requirementId", item.requirementId())
                    .param("taskId", item.taskId())
                    .param("proposed", objectMapper.writeValueAsString(item.proposed()))
                    .update();
        }
    }

    /**
     * 갱신안을 만든 버전과 그 앞의 분석이 끝난 버전 사이에 문장이 바뀐 요구사항 (요구사항 번호 순)
     */
    public List<ChangedRequirement> changedRequirements(Long projectId, Long versionId) {
        Long previous = jdbcClient.sql("""
                        SELECT p.document_version_id FROM document_versions p
                        JOIN document_versions v ON v.document_version_id = :versionId
                        WHERE p.project_id = :projectId AND p.status = 'READY' AND (p.major, p.minor) < (v.major, v.minor)
                        ORDER BY p.major DESC, p.minor DESC LIMIT 1
                        """)
                .param("projectId", projectId)
                .param("versionId", versionId)
                .query(Long.class)
                .optional()
                .orElse(null);
        if (previous == null) {
            return List.of();
        }
        return jdbcClient.sql("""
                        SELECT r.requirement_id, r.req_no, r.priority, prev.text AS before, cur.text AS after
                        FROM requirements r
                        LEFT JOIN requirement_revisions cur
                               ON cur.requirement_id = r.requirement_id AND cur.document_version_id = :versionId
                        LEFT JOIN requirement_revisions prev
                               ON prev.requirement_id = r.requirement_id AND prev.document_version_id = :previous
                        WHERE r.project_id = :projectId
                          AND (cur.requirement_revision_id IS NOT NULL OR prev.requirement_revision_id IS NOT NULL)
                          AND cur.text IS DISTINCT FROM prev.text
                        ORDER BY r.req_no
                        """)
                .param("projectId", projectId)
                .param("versionId", versionId)
                .param("previous", previous)
                .query((rs, rowNum) -> new ChangedRequirement(rs.getLong("requirement_id"), rs.getInt("req_no"),
                        rs.getString("priority"), rs.getString("before"), rs.getString("after")))
                .list();
    }

    public List<TaskInfo> tasksOf(List<Long> requirementIds) {
        if (requirementIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                        SELECT task_id, task_no, sub_no, requirement_id, title, description, status, role FROM tasks
                        WHERE requirement_id IN (:ids) ORDER BY task_no, sub_no NULLS FIRST
                        """)
                .param("ids", requirementIds)
                .query((rs, rowNum) -> new TaskInfo(rs.getLong("task_id"), rs.getInt("task_no"),
                        (Integer) rs.getObject("sub_no"), rs.getLong("requirement_id"), rs.getString("title"),
                        rs.getString("description"), rs.getString("status"), rs.getString("role")))
                .list();
    }

    /**
     * 프로젝트 팀의 개발 직무(FRONTEND · BACKEND) 멤버 (갱신안 알림 대상)
     */
    public List<Long> developers(Long projectId) {
        return jdbcClient.sql("""
                        SELECT DISTINCT tm.user_id FROM team_members tm
                        JOIN projects p ON p.team_id = tm.team_id
                        JOIN team_member_jobs j ON j.team_member_id = tm.team_member_id
                        WHERE p.project_id = :projectId AND tm.status = 'ACTIVE' AND j.job IN ('FRONTEND', 'BACKEND')
                        ORDER BY tm.user_id
                        """)
                .param("projectId", projectId)
                .query(Long.class)
                .list();
    }

    /**
     * @param version   갱신안을 만든 버전 (예: v2.1, 없으면 null)
     * @param appliedAt 가장 최근에 적용한 시각
     */
    public record BatchRow(Long batchId, Long projectId, Long teamId, String triggerType, String status,
                           String version, OffsetDateTime appliedAt, OffsetDateTime notifiedAt) {
    }

    /**
     * @param proposed 바꿀 값과 함께 고른 처리(action) · 고를 때의 확인 종류(reviewKind) · 되돌릴 값(undo)도 담김
     */
    public record ItemRow(Long itemId, Long batchId, String changeType, Long requirementId, Long taskId,
                          Map<String, Object> proposed, String status) {
    }

    public record Overlap(Long taskId, String label, String title, LocalDate from, LocalDate to) {
    }

    public record Candidate(Long userId, String name, List<String> jobs, int tasksInPeriod, boolean sameRequirement) {
    }

    private static final String BATCH = """
            SELECT b.task_update_batch_id, b.project_id, p.team_id, b.trigger_type, b.status, b.applied_at,
                   b.notified_at, CASE WHEN v.document_version_id IS NULL THEN NULL
                                       ELSE 'v' || v.major || '.' || v.minor END AS version
            FROM task_update_batches b
            JOIN projects p ON p.project_id = b.project_id
            LEFT JOIN document_versions v ON v.document_version_id = b.trigger_version_id
            """;

    public Optional<BatchRow> findBatch(Long batchId) {
        return jdbcClient.sql(BATCH + " WHERE b.task_update_batch_id = :id")
                .param("id", batchId)
                .query((rs, rowNum) -> batchRow(rs))
                .optional();
    }

    /**
     * 묶음 행을 잠그고 읽음 (적용 · 되돌리기 · 알림이 겹치지 않게)
     */
    public Optional<BatchRow> lockBatch(Long batchId) {
        return jdbcClient.sql(BATCH + " WHERE b.task_update_batch_id = :id FOR UPDATE OF b")
                .param("id", batchId)
                .query((rs, rowNum) -> batchRow(rs))
                .optional();
    }

    /**
     * 적용 전 갱신안 중 항목이 있는 가장 오래된 것
     */
    public Optional<BatchRow> oldestPending(Long projectId) {
        return jdbcClient.sql(BATCH + """
                         WHERE b.project_id = :projectId AND b.status = 'PENDING'
                           AND EXISTS (SELECT 1 FROM task_update_items i
                                       WHERE i.task_update_batch_id = b.task_update_batch_id AND i.status = 'PENDING')
                         ORDER BY b.created_at, b.task_update_batch_id LIMIT 1
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> batchRow(rs))
                .optional();
    }

    /**
     * AI가 아직 항목을 만들고 있는 갱신안이 있는지
     */
    public boolean generating(Long projectId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM ai_jobs WHERE project_id = :projectId AND kind = 'TASK_UPDATE'
                                       AND status IN ('QUEUED', 'RUNNING'))
                        """)
                .param("projectId", projectId)
                .query(Boolean.class)
                .single();
    }

    /**
     * 뺀 항목이 남은 가장 최근 갱신안
     */
    public Optional<Long> latestWithSkipped(Long projectId) {
        return jdbcClient.sql("""
                        SELECT b.task_update_batch_id FROM task_update_batches b
                        WHERE b.project_id = :projectId
                          AND EXISTS (SELECT 1 FROM task_update_items i
                                      WHERE i.task_update_batch_id = b.task_update_batch_id AND i.status = 'SKIPPED')
                        ORDER BY b.created_at DESC, b.task_update_batch_id DESC LIMIT 1
                        """)
                .param("projectId", projectId)
                .query(Long.class)
                .optional();
    }

    public List<ItemRow> items(Long batchId) {
        return jdbcClient.sql("""
                        SELECT task_update_item_id, task_update_batch_id, change_type, requirement_id, task_id,
                               proposed::text AS proposed, status
                        FROM task_update_items WHERE task_update_batch_id = :batchId ORDER BY task_update_item_id
                        """)
                .param("batchId", batchId)
                .query((rs, rowNum) -> itemRow(rs))
                .list();
    }

    public Optional<ItemRow> findItem(Long itemId) {
        return jdbcClient.sql("""
                        SELECT task_update_item_id, task_update_batch_id, change_type, requirement_id, task_id,
                               proposed::text AS proposed, status
                        FROM task_update_items WHERE task_update_item_id = :id
                        """)
                .param("id", itemId)
                .query((rs, rowNum) -> itemRow(rs))
                .optional();
    }

    public void updateItem(Long itemId, Long taskId, Map<String, Object> proposed, String status) {
        jdbcClient.sql("""
                        UPDATE task_update_items SET task_id = :taskId, proposed = CAST(:proposed AS jsonb), status = :status
                        WHERE task_update_item_id = :id
                        """)
                .param("taskId", taskId)
                .param("proposed", objectMapper.writeValueAsString(proposed))
                .param("status", status)
                .param("id", itemId)
                .update();
    }

    public void updateBatch(Long batchId, String status, OffsetDateTime appliedAt, OffsetDateTime notifiedAt) {
        jdbcClient.sql("""
                        UPDATE task_update_batches SET status = :status, applied_at = :appliedAt, notified_at = :notifiedAt
                        WHERE task_update_batch_id = :id
                        """)
                .param("status", status)
                .param("appliedAt", appliedAt)
                .param("notifiedAt", notifiedAt)
                .param("id", batchId)
                .update();
    }

    /**
     * 되돌릴 수 있는 시간(5초)이 지나고 아직 알리지 않은 갱신안을 알림 보냄으로 바꿈. 서버가 여러 대여도 한 번만 잡힘
     */
    public List<Long> claimToNotify() {
        return jdbcClient.sql("""
                        UPDATE task_update_batches SET notified_at = now()
                        WHERE status IN ('APPLIED', 'PARTIAL') AND notified_at IS NULL
                          AND applied_at <= now() - interval '5 seconds'
                        RETURNING task_update_batch_id
                        """)
                .query(Long.class)
                .list();
    }

    /**
     * 담당자의 열린 태스크 중 기간이 겹치는 것 (가장 늦게 끝나는 것)
     */
    public Optional<Overlap> overlap(Long projectId, Long assigneeId, LocalDate from, LocalDate to) {
        return jdbcClient.sql("""
                        SELECT task_id, task_no, sub_no, title, start_date, end_date FROM tasks
                        WHERE project_id = :projectId AND assignee_id = :assigneeId AND status IN ('TODO', 'IN_PROGRESS')
                          AND start_date <= :to AND end_date >= :from
                        ORDER BY end_date DESC, task_id LIMIT 1
                        """)
                .param("projectId", projectId)
                .param("assigneeId", assigneeId)
                .param("from", from)
                .param("to", to)
                .query((rs, rowNum) -> new Overlap(rs.getLong("task_id"),
                        TaskRepository.label(rs.getInt("task_no"), (Integer) rs.getObject("sub_no")),
                        rs.getString("title"), rs.getObject("start_date", LocalDate.class),
                        rs.getObject("end_date", LocalDate.class)))
                .optional();
    }

    /**
     * 프로젝트 팀의 승인된 멤버 중 role 직무가 있는 사람 (role이 없으면 직무가 있는 모든 사람). 먼저 합류한 순
     *
     * @param from 기간이 없으면 null (열린 태스크를 모두 셈)
     */
    public List<Candidate> candidates(Long projectId, String role, Long requirementId, LocalDate from, LocalDate to) {
        return jdbcClient.sql("""
                        SELECT tm.user_id, u.name,
                               ARRAY(SELECT j.job FROM team_member_jobs j
                                     WHERE j.team_member_id = tm.team_member_id ORDER BY j.job) AS jobs,
                               (SELECT COUNT(*) FROM tasks t
                                WHERE t.project_id = p.project_id AND t.assignee_id = tm.user_id
                                  AND t.status IN ('TODO', 'IN_PROGRESS')
                                  AND (CAST(:from AS date) IS NULL
                                       OR (t.start_date <= CAST(:to AS date) AND t.end_date >= CAST(:from AS date)))
                               ) AS tasks_in_period,
                               EXISTS (SELECT 1 FROM tasks t
                                       WHERE t.project_id = p.project_id AND t.assignee_id = tm.user_id
                                         AND t.requirement_id = :requirementId) AS same_requirement
                        FROM team_members tm
                        JOIN projects p ON p.team_id = tm.team_id
                        JOIN users u ON u.user_id = tm.user_id
                        WHERE p.project_id = :projectId AND tm.status = 'ACTIVE'
                          AND EXISTS (SELECT 1 FROM team_member_jobs j WHERE j.team_member_id = tm.team_member_id
                                      AND (CAST(:role AS varchar) IS NULL OR j.job = :role))
                        ORDER BY tm.joined_at, tm.user_id
                        """)
                .param("projectId", projectId)
                .param("role", role)
                .param("requirementId", requirementId)
                .param("from", from)
                .param("to", to)
                .query((rs, rowNum) -> new Candidate(rs.getLong("user_id"), rs.getString("name"),
                        List.of((String[]) rs.getArray("jobs").getArray()), rs.getInt("tasks_in_period"),
                        rs.getBoolean("same_requirement")))
                .list();
    }

    /**
     * 되돌리기로 방금 만든 태스크를 지움 (갱신안 항목이 가리키던 것도 끊음)
     */
    public void deleteTask(Long taskId) {
        jdbcClient.sql("UPDATE task_update_items SET task_id = NULL WHERE task_id = :id").param("id", taskId).update();
        jdbcClient.sql("DELETE FROM tasks WHERE task_id = :id").param("id", taskId).update();
    }

    public void restoreTask(Long taskId, String title, String description, String status) {
        jdbcClient.sql("""
                        UPDATE tasks SET title = :title, description = :description, status = :status, updated_at = now()
                        WHERE task_id = :id
                        """)
                .param("title", title)
                .param("description", description)
                .param("status", status)
                .param("id", taskId)
                .update();
    }

    private static BatchRow batchRow(ResultSet rs) throws SQLException {
        return new BatchRow(rs.getLong("task_update_batch_id"), rs.getLong("project_id"), rs.getLong("team_id"),
                rs.getString("trigger_type"), rs.getString("status"), rs.getString("version"),
                rs.getObject("applied_at", OffsetDateTime.class), rs.getObject("notified_at", OffsetDateTime.class));
    }

    private ItemRow itemRow(ResultSet rs) throws SQLException {
        String json = rs.getString("proposed");
        Map<String, Object> proposed = json == null ? new LinkedHashMap<>()
                : objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
                });
        return new ItemRow(rs.getLong("task_update_item_id"), rs.getLong("task_update_batch_id"),
                rs.getString("change_type"), (Long) rs.getObject("requirement_id"), (Long) rs.getObject("task_id"),
                proposed, rs.getString("status"));
    }
}
