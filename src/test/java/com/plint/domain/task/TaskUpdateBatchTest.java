package com.plint.domain.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.task.service.TaskUpdateLauncher;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 요구사항이 바뀐 버전으로 태스크 갱신안 만들기 (#42). Claude는 목으로 바꿈.
 * 팀: 대표(기획) · 프론트 개발자 · 프론트+백엔드 개발자 · QA
 */
@SpringBootTest
@AutoConfigureMockMvc
class TaskUpdateBatchTest {

    private static final String DOMAIN = "@taskupd.test.plint";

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
    private TaskUpdateLauncher taskUpdateLauncher;

    @Autowired
    private TransactionTemplate transactionTemplate;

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

    private static final String ANSWER = """
            {"items": [
              {"requirement": "R-01", "action": "MODIFY", "task": "T-01", "title": "가입 폼 UI (20초)", "description": "20초 안에 끝나는 폼", "role": "FRONTEND", "days": 0, "reason": "기준이 20초로 바뀜"},
              {"requirement": "R-01", "action": "ADD", "task": "", "title": "가입 시간 측정", "description": "가입 시간 로그", "role": "BACKEND", "days": 2, "reason": "20초 확인"},
              {"requirement": "R-01", "action": "DELETE", "task": "T-09", "title": "", "description": "", "role": "BACKEND", "days": 0, "reason": "없는 태스크"},
              {"requirement": "R-01", "action": "ADD", "task": "", "title": "가입 정책 문서", "description": "정책 정리", "role": "PLANNER", "days": 1, "reason": "개발 직무 아님"},
              {"requirement": "R-01", "action": "ADD", "task": "", "title": "가입 QA", "description": "20초 확인", "role": "QA", "days": 1, "reason": "개발 직무 아님"}
            ]}
            """;

    @Test
    void 바뀐_요구사항은_AI가_빠진_요구사항은_코드가_갱신안으로_만든다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn(ANSWER);
        long t1 = task(1, r1, "가입 폼 UI", "IN_PROGRESS", frontend);
        long t2 = task(2, r2, "결제 화면", "TODO", frontend);
        task(3, r2, "결제 QA", "DONE", qa);
        long v2 = version(1, 1);
        revision(r1, v2, "회원가입은 20초 이내에 완료할 수 있어야 한다.");

        Long batchId = transactionTemplate.execute(status -> taskUpdateLauncher.queue(projectId, v2, "DECISION"));
        assertThat(batchId).isNotNull();
        long jobId = jdbcTemplate.queryForObject(
                "SELECT ai_job_id FROM ai_jobs WHERE kind = 'TASK_UPDATE' AND target_id = ?", Long.class, batchId);
        assertThat(waitForJob(jobId)).isEqualTo("DONE");

        List<Map<String, Object>> items = jdbcTemplate.queryForList("""
                SELECT change_type, task_id, requirement_id, status, proposed::text AS proposed FROM task_update_items
                WHERE task_update_batch_id = ? ORDER BY task_update_item_id
                """, batchId);
        // 개발 직무(FRONTEND · BACKEND)가 아닌 ADD는 버림, AI에는 팀의 개발 직무만 보여 줌
        assertThat(items).extracting(item -> item.get("change_type")).containsExactly("DELETE", "MODIFY", "ADD");
        verify(claudeClient).askJson(anyString(), contains("팀 개발 직무: FRONTEND, BACKEND\n"), anyMap(), anyLong());
        assertThat(items.get(0)).containsEntry("task_id", t2).containsEntry("status", "PENDING");
        assertThat(items.get(1)).containsEntry("task_id", t1);
        assertThat((String) items.get(1).get("proposed")).contains("가입 폼 UI (20초)").contains("\"before\"");
        assertThat((String) items.get(2).get("proposed")).contains("\"assigneeId\": " + fullstack.getId())
                .contains("startDate");
        assertThat(jdbcTemplate.queryForObject("SELECT trigger_type FROM task_update_batches WHERE task_update_batch_id = ?",
                String.class, batchId)).isEqualTo("DECISION");
        assertThat(jdbcTemplate.queryForList("SELECT DISTINCT user_id FROM notifications WHERE type = 'TASK_UPDATE_CREATED'"
                + " AND team_id = ?", Long.class, teamId)).containsExactlyInAnyOrder(frontend.getId(), fullstack.getId());
    }

    @Test
    void AI_첫_태스크_전이거나_바뀐_요구사항이_없으면_만들지_않는다() {
        long v2 = version(1, 1);
        revision(r1, v2, "회원가입은 30초 이내에 완료할 수 있어야 한다.");
        revision(r2, v2, "결제는 카드만 받는다.");
        assertThat(queue(v2)).isNull();

        task(1, r1, "가입 폼 UI", "TODO", frontend);
        assertThat(queue(v2)).isNull();
    }

    @Test
    void 제안할_것이_없으면_묶음을_지운다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("{\"items\": []}");
        task(1, r1, "가입 폼 UI", "TODO", frontend);
        long v2 = version(1, 1);
        revision(r1, v2, "회원가입은 20초 이내에 완료할 수 있어야 한다.");
        revision(r2, v2, "결제는 카드만 받는다.");

        Long batchId = transactionTemplate.execute(status -> taskUpdateLauncher.queue(projectId, v2, "NEW_VERSION"));
        long jobId = jdbcTemplate.queryForObject(
                "SELECT ai_job_id FROM ai_jobs WHERE kind = 'TASK_UPDATE' AND target_id = ?", Long.class, batchId);
        assertThat(waitForJob(jobId)).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM task_update_batches WHERE task_update_batch_id = ?",
                Integer.class, batchId)).isZero();
    }

    private Long queue(long versionId) {
        return transactionTemplate.execute(status -> taskUpdateLauncher.queue(projectId, versionId, "DECISION"));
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

    private void revision(long requirementId, long version, String text) {
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset, end_offset, created_at)
                VALUES (?, ?, '2. 회원', ?, 0, ?, now())
                """, requirementId, version, text, text.length());
    }

    private String waitForJob(long jobId) throws InterruptedException {
        String status = null;
        for (int i = 0; i < 50; i++) {
            status = jdbcTemplate.queryForObject("SELECT status FROM ai_jobs WHERE ai_job_id = ?", String.class, jobId);
            if ("DONE".equals(status) || "FAILED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return status;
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
