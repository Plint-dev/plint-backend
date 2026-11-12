package com.plint.domain.task.repository;

import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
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
}
