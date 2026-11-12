package com.plint.domain.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.task.service.TaskUpdateNotifyJob;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 태스크 갱신안 조회 · 항목 처리 · 적용 · 실행 취소 (#44). 갱신안은 SQL로 직접 넣음.
 * 팀: 대표(기획) · 프론트 개발자 · 프론트+백엔드 개발자 · QA
 */
@SpringBootTest
@AutoConfigureMockMvc
class TaskUpdateApplyTest {

    private static final String DOMAIN = "@taskapply.test.plint";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TaskUpdateNotifyJob taskUpdateNotifyJob;

    @MockitoBean
    private ClaudeClient claudeClient;

    @MockitoBean
    private OpenAiEmbeddingClient embeddingClient;

    private User owner;
    private User frontend;
    private User fullstack;
    private User qa;
    private long teamId;
    private long projectId;
    private long versionId;
    private long r1;
    private long r2;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(mockMvc.perform(post("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"))).get("teamId").asLong();
        JsonNode created = data(mockMvc.perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .param("name", "반찬앱")
                .param("text", "2. 회원\n가입 정책")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))));
        projectId = created.get("projectId").asLong();
        versionId = created.get("versionId").asLong();
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY' WHERE document_version_id = ?", versionId);

        frontend = member("front", "박도현", false, "FRONTEND");
        fullstack = member("full", "정개발", true, "FRONTEND", "BACKEND");
        qa = member("qa", "오큐에이", false, "QA");

        r1 = requirement(1, "회원가입은 30초 이내에 완료할 수 있어야 한다.");
        r2 = requirement(2, "결제는 카드만 받는다.");
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String issues = "SELECT issue_id FROM issues WHERE project_id IN (" + projects + ")";
            String requirements = "SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + ")";
            waitForRunningJobs(projects);
            jdbcTemplate.update("DELETE FROM notifications WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM task_update_batches WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM pull_requests WHERE github_repo_id IN "
                    + "(SELECT github_repo_id FROM github_repos WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM github_repos WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM decision_changes WHERE decision_id IN "
                    + "(SELECT decision_id FROM decisions WHERE issue_id IN (" + issues + "))");
            jdbcTemplate.update("DELETE FROM decisions WHERE issue_id IN (" + issues + ")");
            jdbcTemplate.update("DELETE FROM issue_requirements WHERE issue_id IN (" + issues + ")");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN (" + requirements + ")");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    private long t1;
    private long t2;
    private long t3;
    private long batchId;
    private long modifyInProgress;
    private long addNoAssignee;
    private long addConflict;
    private long modifyAuto;
    private long deleteAuto;

    /**
     * T-01 진행 중(프론트) · T-02 할 일(프론트) · T-03 할 일(풀스택, 11/3~11/5)에 대한 갱신안:
     * 진행 중 수정 · 담당자 없는 추가 · 풀스택 기간이 겹치는 추가 · 할 일 수정 · 할 일 삭제
     */
    private void prepare() {
        t1 = task(1, r1, "가입 폼 UI", "IN_PROGRESS", frontend);
        t2 = task(2, r1, "가입 완료 화면", "TODO", frontend);
        t3 = task(3, r2, "결제 API", "TODO", fullstack);
        jdbcTemplate.update("UPDATE tasks SET start_date = '2026-11-03', end_date = '2026-11-05' WHERE task_id = ?", t3);
        long v2 = version(1, 1);
        batchId = jdbcTemplate.queryForObject("""
                INSERT INTO task_update_batches (project_id, trigger_type, status, created_at, trigger_version_id)
                VALUES (?, 'DECISION', 'PENDING', now(), ?) RETURNING task_update_batch_id
                """, Long.class, projectId, v2);
        modifyInProgress = item("MODIFY", r1, t1, """
                {"title": "가입 폼 UI (20초)", "description": "20초 폼", "before": {"title": "가입 폼 UI"}, "reason": "기준 변경"}""");
        addNoAssignee = item("ADD", r1, null, """
                {"title": "가입 시간 측정", "role": "BACKEND", "days": 2, "assigneeId": null, "startDate": "2026-11-10", "endDate": "2026-11-11"}""");
        addConflict = item("ADD", r2, null, """
                {"title": "결제 실패 화면", "role": "FRONTEND", "days": 3, "assigneeId": %d, "startDate": "2026-11-04", "endDate": "2026-11-06"}"""
                .formatted(fullstack.getId()));
        modifyAuto = item("MODIFY", r1, t2, """
                {"title": "가입 완료 화면 (20초 안내)", "description": null, "before": {"title": "가입 완료 화면"}}""");
        deleteAuto = item("DELETE", r2, t3, """
                {"before": {"title": "결제 API", "status": "TODO"}, "reason": "요구사항이 빠짐"}""");
    }

    @Test
    void 대기_중_갱신안과_확인할_항목을_나눠_보여준다() throws Exception {
        prepare();
        JsonNode pending = data(mockMvc.perform(get("/api/v1/projects/" + projectId + "/task-updates")
                .header(HttpHeaders.AUTHORIZATION, bearer(frontend))).andExpect(status().isOk()));
        assertThat(pending.at("/pending/batchId").asLong()).isEqualTo(batchId);
        assertThat(pending.at("/pending/version").asString()).isEqualTo("v1.1");
        assertThat(pending.at("/pending/counts/add").asInt()).isEqualTo(2);
        assertThat(pending.at("/pending/counts/modify").asInt()).isEqualTo(2);
        assertThat(pending.at("/skipped/count").asInt()).isZero();

        JsonNode detail = data(mockMvc.perform(get("/api/v1/task-updates/" + batchId)
                .header(HttpHeaders.AUTHORIZATION, bearer(frontend))).andExpect(status().isOk()));
        assertThat(detail.get("remainingChecks").asInt()).isEqualTo(3);
        assertThat(detail.get("needsReview")).extracting(n -> n.get("reviewKind").asString())
                .containsExactly("IN_PROGRESS", "NO_ASSIGNEE", "SCHEDULE_CONFLICT");
        JsonNode conflict = detail.get("needsReview").get(2);
        assertThat(conflict.at("/conflictWith/label").asString()).isEqualTo("T-03");
        assertThat(conflict.at("/postponeTo/from").asString()).isEqualTo("2026-11-06");
        assertThat(conflict.at("/postponeTo/to").asString()).isEqualTo("2026-11-08");
        assertThat(detail.get("needsReview").get(0).at("/task/assignee/name").asString()).isEqualTo("박도현");
        assertThat(detail.get("auto")).hasSize(2);
        assertThat(detail.at("/auto/0/requirement/label").asString()).isEqualTo("R-01");
        assertThat(detail.at("/auto/0/items/0/before").asString()).isEqualTo("가입 완료 화면");
        assertThat(detail.at("/auto/0/items/0/after").asString()).isEqualTo("가입 완료 화면 (20초 안내)");

        mockMvc.perform(get("/api/v1/task-updates/" + batchId).header(HttpHeaders.AUTHORIZATION, bearer(qa)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/task-updates/999999999").header(HttpHeaders.AUTHORIZATION, bearer(frontend)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_404_BATCH_NOT_FOUND"));
    }

    @Test
    void 확인_항목을_처리하고_적용한_뒤_5초_안에_되돌린다() throws Exception {
        prepare();
        mockMvc.perform(post("/api/v1/task-updates/" + batchId + "/apply")
                        .header(HttpHeaders.AUTHORIZATION, bearer(frontend)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_409_CHECKS_REMAINING"));

        handle(modifyInProgress, "{\"action\": \"KEEP_OVERLAP\"}").andExpect(status().isBadRequest());
        handle(modifyInProgress, "{\"action\": \"CHECKED\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remainingChecks").value(2));
        // 태스크 직무는 개발 직무만
        handle(addNoAssignee, "{\"action\": \"CHECKED\", \"proposed\": {\"assigneeId\": %d, \"role\": \"QA\"}}"
                .formatted(fullstack.getId())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"))
                .andExpect(jsonPath("$.message").value("role은 FRONTEND / BACKEND 중에서 보내 주세요."));
        handle(addNoAssignee, "{\"action\": \"CHECKED\", \"proposed\": {\"assigneeId\": %d, \"role\": null}}"
                .formatted(fullstack.getId())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TASK_400_ROLE_REQUIRED"));
        handle(addNoAssignee, "{\"action\": \"CHECKED\", \"proposed\": {\"assigneeId\": %d, \"role\": \"BACKEND\"}}"
                .formatted(fullstack.getId())).andExpect(status().isOk());
        handle(addConflict, "{\"action\": \"POSTPONE\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.proposed.startDate").value("2026-11-06"))
                .andExpect(jsonPath("$.data.remainingChecks").value(0));
        handle(deleteAuto, "{\"action\": \"EXCLUDE\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SKIPPED"));

        JsonNode applied = data(mockMvc.perform(post("/api/v1/task-updates/" + batchId + "/apply")
                .header(HttpHeaders.AUTHORIZATION, bearer(frontend))).andExpect(status().isOk()));
        assertThat(applied.get("status").asString()).isEqualTo("PARTIAL");
        assertThat(applied.at("/applied/add").asInt()).isEqualTo(2);
        assertThat(applied.at("/applied/modify").asInt()).isEqualTo(2);
        assertThat(applied.get("skipped").asInt()).isEqualTo(1);
        assertThat(applied.get("undoUntil").asString()).endsWith("+09:00");
        assertThat(title(t1)).isEqualTo("가입 폼 UI (20초)");
        assertThat(title(t2)).isEqualTo("가입 완료 화면 (20초 안내)");
        assertThat(taskStatus(t3)).isEqualTo("TODO");
        assertThat(jdbcTemplate.queryForList("SELECT title FROM tasks WHERE project_id = ? AND created_via = 'UPDATE' "
                + "ORDER BY task_no", String.class, projectId)).containsExactly("가입 시간 측정", "결제 실패 화면");
        assertThat(jdbcTemplate.queryForObject("SELECT start_date FROM tasks WHERE title = '결제 실패 화면' AND project_id = ?",
                LocalDate.class, projectId)).isEqualTo(LocalDate.of(2026, 11, 6));

        mockMvc.perform(post("/api/v1/task-updates/" + batchId + "/undo")
                        .header(HttpHeaders.AUTHORIZATION, bearer(frontend)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        assertThat(title(t1)).isEqualTo("가입 폼 UI");
        assertThat(title(t2)).isEqualTo("가입 완료 화면");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND created_via = 'UPDATE'",
                Integer.class, projectId)).isZero();
        assertThat(jdbcTemplate.queryForList("SELECT status FROM task_update_items WHERE task_update_batch_id = ? "
                + "ORDER BY task_update_item_id", String.class, batchId))
                .containsExactly("PENDING", "PENDING", "PENDING", "PENDING", "SKIPPED");

        // 고른 처리는 남아 있어 바로 다시 적용할 수 있음
        mockMvc.perform(post("/api/v1/task-updates/" + batchId + "/apply")
                .header(HttpHeaders.AUTHORIZATION, bearer(frontend))).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE task_update_batches SET applied_at = applied_at - interval '10 seconds' "
                + "WHERE task_update_batch_id = ?", batchId);
        mockMvc.perform(post("/api/v1/task-updates/" + batchId + "/undo")
                        .header(HttpHeaders.AUTHORIZATION, bearer(frontend)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_409_UNDO_EXPIRED"));

        taskUpdateNotifyJob.notifyApplied();
        assertThat(jdbcTemplate.queryForList("SELECT user_id || ':' || type FROM notifications WHERE team_id = ? "
                + "AND type IN ('TASK_ASSIGNED', 'REQ_CHANGED_ON_TASK')", String.class, teamId))
                .containsExactlyInAnyOrder(fullstack.getId() + ":TASK_ASSIGNED", fullstack.getId() + ":TASK_ASSIGNED");
        taskUpdateNotifyJob.notifyApplied();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE team_id = ? "
                + "AND type IN ('TASK_ASSIGNED', 'REQ_CHANGED_ON_TASK')", Integer.class, teamId)).isEqualTo(2);

        JsonNode pending = data(mockMvc.perform(get("/api/v1/projects/" + projectId + "/task-updates")
                .header(HttpHeaders.AUTHORIZATION, bearer(frontend))));
        assertThat(pending.get("pending").isNull()).isTrue();
        assertThat(pending.at("/skipped/count").asInt()).isEqualTo(1);
        assertThat(pending.at("/skipped/batchId").asLong()).isEqualTo(batchId);

        // 뺀 항목을 다시 넣어 적용하면 APPLIED
        handle(deleteAuto, "{\"action\": \"INCLUDE\"}").andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/task-updates/" + batchId + "/apply")
                        .header(HttpHeaders.AUTHORIZATION, bearer(fullstack)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.applied.delete").value(1));
        assertThat(taskStatus(t3)).isEqualTo("CANCELED");
        handle(deleteAuto, "{\"action\": \"EXCLUDE\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_409_BATCH_APPLIED"));
    }

    @Test
    void 확인_항목이_남아도_force면_제안대로_적용한다() throws Exception {
        prepare();
        mockMvc.perform(post("/api/v1/task-updates/" + batchId + "/apply")
                        .header(HttpHeaders.AUTHORIZATION, bearer(frontend))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"force\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPLIED"));
        assertThat(title(t1)).isEqualTo("가입 폼 UI (20초)");
        assertThat(taskStatus(t3)).isEqualTo("CANCELED");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND created_via = 'UPDATE'",
                Integer.class, projectId)).isEqualTo(2);
    }

    @Test
    void 담당자_후보는_직무가_맞고_기간_안_태스크가_적은_순이다() throws Exception {
        prepare();
        JsonNode candidates = data(mockMvc.perform(get("/api/v1/task-update-items/" + addConflict + "/assignee-candidates")
                .header(HttpHeaders.AUTHORIZATION, bearer(frontend))).andExpect(status().isOk()));
        assertThat(candidates).extracting(c -> c.get("userId").asLong())
                .containsExactly(frontend.getId(), fullstack.getId());
        assertThat(candidates.get(1).get("tasksInPeriod").asInt()).isEqualTo(1);
        assertThat(candidates.get(1).get("sameRequirement").asBoolean()).isTrue();

        mockMvc.perform(get("/api/v1/task-update-items/" + modifyAuto + "/assignee-candidates")
                        .header(HttpHeaders.AUTHORIZATION, bearer(frontend)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/task-update-items/999999999/assignee-candidates")
                        .header(HttpHeaders.AUTHORIZATION, bearer(frontend)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_404_ITEM_NOT_FOUND"));
    }

    private ResultActions handle(long itemId, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/task-update-items/" + itemId)
                .header(HttpHeaders.AUTHORIZATION, bearer(frontend))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private long item(String change, long requirementId, Long taskId, String proposed) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO task_update_items (task_update_batch_id, change_type, requirement_id, task_id, proposed, status)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), 'PENDING') RETURNING task_update_item_id
                """, Long.class, batchId, change, requirementId, taskId, proposed);
    }

    private String title(long taskId) {
        return jdbcTemplate.queryForObject("SELECT title FROM tasks WHERE task_id = ?", String.class, taskId);
    }

    private String taskStatus(long taskId) {
        return jdbcTemplate.queryForObject("SELECT status FROM tasks WHERE task_id = ?", String.class, taskId);
    }

    private long task(int taskNo, long requirementId, String title, String status, User assignee) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO tasks (project_id, task_no, requirement_id, title, status, assignee_id, created_via,
                                   created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'AI', now(), now()) RETURNING task_id
                """, Long.class, projectId, taskNo, requirementId, title, status, assignee.getId());
    }

    private long version(int major, int minor) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, ?, ?, 'DECISION', '{"type": "doc", "content": []}', 'READY', ?, now())
                RETURNING document_version_id
                """, Long.class, projectId, major, minor, owner.getId());
    }

    private void waitForRunningJobs(String projects) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            Integer running = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai_jobs WHERE project_id IN (" + projects
                    + ") AND status IN ('QUEUED', 'RUNNING')", Integer.class);
            if (running == null || running == 0) {
                return;
            }
            Thread.sleep(100);
        }
    }

    private long requirement(int reqNo, String text) {
        long id = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                VALUES (?, ?, '{POLICY}', 'MUST', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId, reqNo);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset, end_offset, created_at)
                VALUES (?, ?, '2. 회원', ?, 0, ?, now())
                """, id, versionId, text, text.length());
        return id;
    }

    // 대표보다 나중에 합류한 멤버
    private User member(String localPart, String name, boolean admin, String... jobs) {
        User user = user(localPart, name);
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, ?, false, 'ACTIVE', now() + interval '1 minute', now()) RETURNING team_member_id
                """, Long.class, teamId, user.getId(), admin);
        for (String job : jobs) {
            jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, ?)", memberId, job);
        }
        return user;
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private String bearer(User user) {
        return "Bearer " + jwtTokenProvider.createAccessToken(user.getId());
    }
}
