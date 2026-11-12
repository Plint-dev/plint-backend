package com.plint.domain.task.repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 태스크 조회 · 저장. 번호는 상위 태스크 T-08, 세부 태스크 T-08-1 (task_no 같고 sub_no 1부터)
 */
@Repository
@RequiredArgsConstructor
public class TaskRepository {

    private static final String OPEN_ISSUE_STATUSES = "('DISCUSSION', 'REQUESTING', 'HELD')";

    private final JdbcClient jdbcClient;

    /**
     * @param blocked 연결 요구사항에 결정 대기 이슈가 있음
     * @param mark    가장 최근에 적용한 갱신안 항목 (ADD → NEW, MODIFY → CHANGED)
     */
    public record Row(Long taskId, Long projectId, Long teamId, int taskNo, Integer subNo, Long parentId,
                      Long requirementId, String title, String description, String status, String role,
                      Long assigneeId, String assigneeName, LocalDate startDate, LocalDate endDate,
                      boolean periodConfirmed, String createdVia, boolean blocked, String mark) {

        public String label() {
            return TaskRepository.label(taskNo, subNo);
        }
    }

    public record Requirement(Long requirementId, int reqNo, String text) {
    }

    public record NewTask(Long projectId, Long parentId, Long requirementId, String title, String description,
                          String role, Long assigneeId, LocalDate startDate, LocalDate endDate,
                          boolean periodConfirmed, String createdVia) {
    }

    public record PullRequest(Long prId, int number, String title, String state, String branch, String author,
                              String review, String checks, String url, String linkType) {
    }

    public record Decision(Long issueId, int issueNo, String title) {
    }

    public record Member(Long userId, Set<String> jobs) {
    }

    public static String label(int taskNo, Integer subNo) {
        String label = "T-%02d".formatted(taskNo);
        return subNo == null ? label : label + "-" + subNo;
    }

    private static final String SELECT = """
            SELECT t.task_id, t.project_id, p.team_id, t.task_no, t.sub_no, t.parent_id, t.requirement_id, t.title,
                   t.description, t.status, t.role, t.assignee_id, u.name AS assignee_name, t.start_date, t.end_date,
                   t.period_confirmed, t.created_via,
                   EXISTS (SELECT 1 FROM issue_requirements ir JOIN issues i ON i.issue_id = ir.issue_id
                           WHERE ir.requirement_id = t.requirement_id AND i.status IN %s) AS blocked,
                   (SELECT CASE item.change_type WHEN 'ADD' THEN 'NEW' ELSE 'CHANGED' END
                    FROM task_update_items item
                    WHERE item.task_id = t.task_id AND item.status = 'APPLIED' AND item.change_type IN ('ADD', 'MODIFY')
                      AND item.task_update_batch_id = (
                          SELECT b.task_update_batch_id FROM task_update_batches b
                          WHERE b.project_id = t.project_id AND b.applied_at IS NOT NULL
                          ORDER BY b.applied_at DESC LIMIT 1)
                    LIMIT 1) AS mark
            FROM tasks t
            JOIN projects p ON p.project_id = t.project_id
            LEFT JOIN users u ON u.user_id = t.assignee_id
            """.formatted(OPEN_ISSUE_STATUSES);

    public List<Row> rows(Long projectId) {
        return jdbcClient.sql(SELECT + " WHERE t.project_id = :projectId ORDER BY t.task_no, t.sub_no NULLS FIRST")
                .param("projectId", projectId)
                .query(TaskRepository::row)
                .list();
    }

    public Optional<Row> find(Long taskId) {
        return jdbcClient.sql(SELECT + " WHERE t.task_id = :taskId")
                .param("taskId", taskId)
                .query(TaskRepository::row)
                .optional();
    }

    public List<Row> children(Long parentId) {
        return jdbcClient.sql(SELECT + " WHERE t.parent_id = :parentId ORDER BY t.sub_no")
                .param("parentId", parentId)
                .query(TaskRepository::row)
                .list();
    }

    /**
     * 프로젝트의 지워지지 않은 요구사항과 분석이 끝난 가장 최근 버전의 문장
     */
    public List<Requirement> requirements(Long projectId) {
        return jdbcClient.sql("""
                        SELECT r.requirement_id, r.req_no, latest.text FROM requirements r
                        LEFT JOIN LATERAL (
                            SELECT rr.text FROM requirement_revisions rr
                            JOIN document_versions v ON v.document_version_id = rr.document_version_id
                            WHERE rr.requirement_id = r.requirement_id AND v.status = 'READY'
                            ORDER BY v.major DESC, v.minor DESC LIMIT 1
                        ) latest ON true
                        WHERE r.project_id = :projectId
                        ORDER BY r.req_no
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new Requirement(rs.getLong("requirement_id"), rs.getInt("req_no"),
                        rs.getString("text")))
                .list();
    }

    public boolean isLiveRequirement(Long projectId, Long requirementId) {
        return !jdbcClient.sql("""
                        SELECT 1 FROM requirements
                        WHERE requirement_id = :id AND project_id = :projectId AND deleted_in_version_id IS NULL
                        """)
                .param("id", requirementId)
                .param("projectId", projectId)
                .query(Integer.class).list().isEmpty();
    }

    /**
     * AI 첫 태스크를 만들었는지 (만든 태스크가 있거나 생성 작업이 끝남)
     */
    public boolean generated(Long projectId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM tasks WHERE project_id = :projectId AND created_via = 'AI')
                            OR EXISTS (SELECT 1 FROM ai_jobs WHERE project_id = :projectId AND kind = 'TASK_GENERATE'
                                       AND status = 'DONE')
                        """)
                .param("projectId", projectId)
                .query(Boolean.class)
                .single();
    }

    public int unlinkedPrCount(Long projectId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM pull_requests pr JOIN github_repos g ON g.github_repo_id = pr.github_repo_id
                        WHERE g.project_id = :projectId AND pr.state = 'OPEN'
                          AND NOT EXISTS (SELECT 1 FROM task_pull_requests tp WHERE tp.pull_request_id = pr.pull_request_id)
                        """)
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    public boolean githubConnected(Long projectId) {
        return !jdbcClient.sql("SELECT 1 FROM github_repos WHERE project_id = :projectId AND disconnected_at IS NULL")
                .param("projectId", projectId)
                .query(Integer.class).list().isEmpty();
    }

    public List<PullRequest> pullRequests(Long taskId) {
        return jdbcClient.sql("""
                        SELECT pr.pull_request_id, pr.number, pr.title, pr.state, pr.branch, pr.author_login,
                               pr.review_state, pr.checks_state, pr.url, tp.link_type
                        FROM task_pull_requests tp JOIN pull_requests pr ON pr.pull_request_id = tp.pull_request_id
                        WHERE tp.task_id = :taskId
                        ORDER BY pr.updated_at DESC, pr.number DESC
                        """)
                .param("taskId", taskId)
                .query((rs, rowNum) -> new PullRequest(rs.getLong("pull_request_id"), rs.getInt("number"),
                        rs.getString("title"), rs.getString("state"), rs.getString("branch"),
                        rs.getString("author_login"), rs.getString("review_state"), rs.getString("checks_state"),
                        rs.getString("url"), rs.getString("link_type")))
                .list();
    }

    /**
     * 결정 갱신안(DECISION)이 적용돼 이 태스크가 생기거나 바뀌었으면, 그 요구사항을 바꾼 가장 최근 승인 결정
     */
    public Optional<Decision> changedByDecision(Long taskId, Long requirementId) {
        boolean changed = !jdbcClient.sql("""
                        SELECT 1 FROM task_update_items item
                        JOIN task_update_batches b ON b.task_update_batch_id = item.task_update_batch_id
                        WHERE item.task_id = :taskId AND item.status = 'APPLIED' AND b.trigger_type = 'DECISION'
                        """)
                .param("taskId", taskId)
                .query(Integer.class).list().isEmpty();
        if (!changed || requirementId == null) {
            return Optional.empty();
        }
        return jdbcClient.sql("""
                        SELECT i.issue_id, i.issue_no, i.title FROM decisions d
                        JOIN issues i ON i.issue_id = d.issue_id
                        WHERE d.result = 'APPROVED'
                          AND EXISTS (SELECT 1 FROM decision_changes dc
                                      WHERE dc.decision_id = d.decision_id AND dc.requirement_id = :requirementId)
                        ORDER BY d.decided_at DESC LIMIT 1
                        """)
                .param("requirementId", requirementId)
                .query((rs, rowNum) -> new Decision(rs.getLong("issue_id"), rs.getInt("issue_no"),
                        rs.getString("title")))
                .optional();
    }

    /**
     * 프로젝트 팀의 승인된 멤버와 직무 (먼저 합류한 순)
     */
    public List<Member> members(Long projectId) {
        return jdbcClient.sql("""
                        SELECT tm.user_id, ARRAY(SELECT j.job FROM team_member_jobs j
                                                 WHERE j.team_member_id = tm.team_member_id ORDER BY j.job) AS jobs
                        FROM team_members tm JOIN projects p ON p.team_id = tm.team_id
                        WHERE p.project_id = :projectId AND tm.status = 'ACTIVE'
                        ORDER BY tm.joined_at, tm.user_id
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> {
                    Array jobs = rs.getArray("jobs");
                    return new Member(rs.getLong("user_id"),
                            jobs == null ? Set.of() : Set.of((String[]) jobs.getArray()));
                })
                .list();
    }

    /**
     * 사람마다 이 프로젝트에서 이미 맡은 열린 태스크의 마지막 날
     */
    public Map<Long, LocalDate> busyUntil(Long projectId) {
        Map<Long, LocalDate> busy = new HashMap<>();
        jdbcClient.sql("""
                        SELECT assignee_id, MAX(end_date) AS until FROM tasks
                        WHERE project_id = :projectId AND assignee_id IS NOT NULL AND end_date IS NOT NULL
                          AND status IN ('TODO', 'IN_PROGRESS')
                        GROUP BY assignee_id
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> busy.put(rs.getLong("assignee_id"), rs.getObject("until", LocalDate.class)))
                .list();
        return busy;
    }

    public void lockProject(Long projectId) {
        jdbcClient.sql("SELECT project_id FROM projects WHERE project_id = :projectId FOR UPDATE")
                .param("projectId", projectId)
                .query(Long.class)
                .single();
    }

    /**
     * 프로젝트를 잠근 트랜잭션 안에서 부를 것. 세부 태스크면 상위 번호 아래 다음 sub_no
     */
    public Long insert(NewTask task) {
        int[] number = nextNumber(task.projectId(), task.parentId());
        return jdbcClient.sql("""
                        INSERT INTO tasks (project_id, task_no, sub_no, parent_id, requirement_id, title, description,
                                           status, role, assignee_id, start_date, end_date, period_confirmed, created_via,
                                           created_at, updated_at)
                        VALUES (:projectId, :taskNo, :subNo, :parentId, :requirementId, :title, :description, 'TODO',
                                :role, :assigneeId, :startDate, :endDate, :periodConfirmed, :createdVia, now(), now())
                        RETURNING task_id
                        """)
                .param("projectId", task.projectId())
                .param("taskNo", number[0])
                .param("subNo", number[1] == 0 ? null : number[1])
                .param("parentId", task.parentId())
                .param("requirementId", task.requirementId())
                .param("title", task.title())
                .param("description", task.description())
                .param("role", task.role())
                .param("assigneeId", task.assigneeId())
                .param("startDate", task.startDate())
                .param("endDate", task.endDate())
                .param("periodConfirmed", task.periodConfirmed())
                .param("createdVia", task.createdVia())
                .query(Long.class)
                .single();
    }

    /**
     * 상위 태스크를 바꾸면 번호도 다시 매김 (프로젝트를 잠근 트랜잭션 안에서 부를 것)
     */
    public void moveParent(Long taskId, Long projectId, Long parentId, Long requirementId) {
        int[] number = nextNumber(projectId, parentId);
        jdbcClient.sql("""
                        UPDATE tasks SET parent_id = :parentId, task_no = :taskNo, sub_no = :subNo,
                                         requirement_id = :requirementId, updated_at = now()
                        WHERE task_id = :taskId
                        """)
                .param("parentId", parentId)
                .param("taskNo", number[0])
                .param("subNo", number[1] == 0 ? null : number[1])
                .param("requirementId", requirementId)
                .param("taskId", taskId)
                .update();
    }

    /**
     * @param periodSent 기간을 보냈으면 확정 (AI 예상 기간을 고치거나 확인함)
     */
    public void update(Long taskId, String status, Long assigneeId, String role, LocalDate startDate,
                       LocalDate endDate, boolean periodSent, String title, String description) {
        jdbcClient.sql("""
                        UPDATE tasks SET status = :status, assignee_id = :assigneeId, role = :role,
                                         start_date = :startDate, end_date = :endDate,
                                         period_confirmed = period_confirmed OR :periodSent, title = :title,
                                         description = :description, updated_at = now()
                        WHERE task_id = :taskId
                        """)
                .param("status", status)
                .param("assigneeId", assigneeId)
                .param("role", role)
                .param("startDate", startDate)
                .param("endDate", endDate)
                .param("periodSent", periodSent)
                .param("title", title)
                .param("description", description)
                .param("taskId", taskId)
                .update();
    }

    // {task_no, sub_no(상위 태스크면 0)}
    private int[] nextNumber(Long projectId, Long parentId) {
        if (parentId == null) {
            int taskNo = jdbcClient.sql("SELECT COALESCE(MAX(task_no), 0) + 1 FROM tasks WHERE project_id = :projectId")
                    .param("projectId", projectId)
                    .query(Integer.class)
                    .single();
            return new int[]{taskNo, 0};
        }
        return jdbcClient.sql("""
                        SELECT p.task_no, COALESCE((SELECT MAX(c.sub_no) FROM tasks c
                                                    WHERE c.project_id = p.project_id AND c.task_no = p.task_no), 0) + 1
                        FROM tasks p WHERE p.task_id = :parentId
                        """)
                .param("parentId", parentId)
                .query((rs, rowNum) -> new int[]{rs.getInt(1), rs.getInt(2)})
                .single();
    }

    private static Row row(ResultSet rs, int rowNum) throws SQLException {
        return new Row(rs.getLong("task_id"), rs.getLong("project_id"), rs.getLong("team_id"), rs.getInt("task_no"),
                (Integer) rs.getObject("sub_no"), (Long) rs.getObject("parent_id"),
                (Long) rs.getObject("requirement_id"), rs.getString("title"), rs.getString("description"),
                rs.getString("status"), rs.getString("role"), (Long) rs.getObject("assignee_id"),
                rs.getString("assignee_name"), rs.getObject("start_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getBoolean("period_confirmed"), rs.getString("created_via"), rs.getBoolean("blocked"),
                rs.getString("mark"));
    }
}
