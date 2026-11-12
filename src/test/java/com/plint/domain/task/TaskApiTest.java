package com.plint.domain.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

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
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 태스크 목록 (TSK-02) · 추가 (TSK-03) · 상세 (TSK-04) · 수정 (TSK-05).
 * 팀: 대표(기획) · 프론트 개발자 · 프론트+백엔드 개발자 · QA
 */
@SpringBootTest
@AutoConfigureMockMvc
class TaskApiTest {

    private static final String DOMAIN = "@task.test.plint";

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
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String issues = "SELECT issue_id FROM issues WHERE project_id IN (" + projects + ")";
            String requirements = "SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + ")";
            jdbcTemplate.update("DELETE FROM notifications WHERE team_id = ?", id);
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

    // ---- TSK-02 목록

    @Test
    void 요구사항별로_묶고_세부_태스크는_children에_넣는다() throws Exception {
        long t1 = task(1, null, null, r1, "가입 폼 UI", "IN_PROGRESS", frontend, "AI");
        task(1, 1, t1, r1, "입력값 검사", "TODO", frontend, "MANUAL");
        task(2, null, null, r1, "가입 API", "DONE", fullstack, "AI");
        task(3, null, null, null, "배포 준비", "TODO", null, "MANUAL");

        list(frontend, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.generated").value(true))
                .andExpect(jsonPath("$.data.unlinkedPrCount").value(0))
                .andExpect(jsonPath("$.data.groups", hasSize(2)))
                .andExpect(jsonPath("$.data.groups[0].requirement.label").value("R-01"))
                .andExpect(jsonPath("$.data.groups[0].requirement.text").value("회원가입은 30초 이내에 완료할 수 있어야 한다."))
                .andExpect(jsonPath("$.data.groups[0].done").value(1))
                .andExpect(jsonPath("$.data.groups[0].total").value(2))
                .andExpect(jsonPath("$.data.groups[0].tasks[0].label").value("T-01"))
                .andExpect(jsonPath("$.data.groups[0].tasks[0].assignee.name").value("박도현"))
                .andExpect(jsonPath("$.data.groups[0].tasks[0].children[0].label").value("T-01-1"))
                .andExpect(jsonPath("$.data.groups[1].requirement").doesNotExist())
                .andExpect(jsonPath("$.data.groups[1].tasks[0].label").value("T-03"));
    }

    @Test
    void 결정_대기_이슈가_걸린_요구사항의_태스크는_막힘이고_BLOCKED로_거른다() throws Exception {
        task(1, null, null, r1, "가입 폼 UI", "TODO", frontend, "AI");
        task(2, null, null, r2, "결제 화면", "TODO", frontend, "AI");
        openIssue(r2);

        list(frontend, "?statuses=BLOCKED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.groups", hasSize(1)))
                .andExpect(jsonPath("$.data.groups[0].tasks[0].label").value("T-02"))
                .andExpect(jsonPath("$.data.groups[0].tasks[0].blocked").value(true));
    }

    @Test
    void 내_태스크와_직무로_거른다() throws Exception {
        task(1, null, null, r1, "가입 폼 UI", "TODO", frontend, "AI");
        jdbcTemplate.update("UPDATE tasks SET role = 'FRONTEND' WHERE project_id = ?", projectId);
        task(2, null, null, r1, "가입 API", "TODO", fullstack, "AI");
        jdbcTemplate.update("UPDATE tasks SET role = 'BACKEND' WHERE project_id = ? AND task_no = 2", projectId);

        list(fullstack, "?mine=true")
                .andExpect(jsonPath("$.data.groups[0].tasks", hasSize(1)))
                .andExpect(jsonPath("$.data.groups[0].tasks[0].label").value("T-02"));
        list(fullstack, "?roles=FRONTEND")
                .andExpect(jsonPath("$.data.groups[0].tasks", hasSize(1)))
                .andExpect(jsonPath("$.data.groups[0].tasks[0].label").value("T-01"));
        list(fullstack, "?statuses=WRONG").andExpect(status().isBadRequest());
    }

    @Test
    void 개발_직무가_아니면_403() throws Exception {
        list(qa, "").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
        list(owner, "").andExpect(status().isForbidden());
        list(user("outsider", "외부인"), "").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_403_NOT_MEMBER"));
    }

    // ---- TSK-03 추가

    @Test
    void AI_첫_태스크_전에는_추가할_수_없다() throws Exception {
        create(frontend, "{\"title\": \"결제 실패 화면\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_409_NOT_GENERATED"));
    }

    @Test
    void 태스크를_추가하면_다음_번호와_막힘을_돌려주고_담당자에게_알린다() throws Exception {
        task(1, null, null, r1, "가입 폼 UI", "TODO", frontend, "AI");
        openIssue(r2);

        long taskId = data(create(fullstack, """
                {"title": "  결제 실패 화면 ", "requirementId": %d, "assigneeId": %d,
                 "startDate": "2026-10-27", "endDate": "2026-10-29"}
                """.formatted(r2, frontend.getId()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.label").value("T-02"))
                .andExpect(jsonPath("$.data.blocked").value(true))).get("taskId").asLong();

        assertThat(jdbcTemplate.queryForMap("SELECT title, role, status, created_via FROM tasks WHERE task_id = ?", taskId))
                .containsEntry("title", "결제 실패 화면").containsEntry("role", "FRONTEND")
                .containsEntry("status", "TODO").containsEntry("created_via", "MANUAL");
        assertThat(notifications(frontend)).containsExactly("TASK_ASSIGNED");
    }

    @Test
    void 세부_태스크는_상위_번호_아래로_매기고_요구사항을_따른다() throws Exception {
        long t1 = task(1, null, null, r1, "가입 폼 UI", "TODO", frontend, "AI");

        long childId = data(create(frontend, "{\"title\": \"입력값 검사\", \"parentId\": %d}".formatted(t1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.label").value("T-01-1"))).get("taskId").asLong();
        assertThat(jdbcTemplate.queryForObject("SELECT requirement_id FROM tasks WHERE task_id = ?", Long.class, childId))
                .isEqualTo(r1);
        create(frontend, "{\"title\": \"손자\", \"parentId\": %d}".formatted(childId))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 직무가_여러_개인_담당자는_담당_직무가_필요하다() throws Exception {
        task(1, null, null, r1, "가입 폼 UI", "TODO", frontend, "AI");

        create(frontend, "{\"title\": \"가입 API\", \"assigneeId\": %d}".formatted(fullstack.getId()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TASK_400_ROLE_REQUIRED"));
        create(frontend, "{\"title\": \"가입 API\", \"assigneeId\": %d, \"role\": \"QA\"}".formatted(fullstack.getId()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
        create(frontend, "{\"title\": \"가입 API\", \"assigneeId\": %d, \"role\": \"BACKEND\"}".formatted(fullstack.getId()))
                .andExpect(status().isCreated());
    }

    // ---- TSK-04 상세

    @Test
    void 상세는_요구사항_상위_세부_PR을_돌려준다() throws Exception {
        long t1 = task(1, null, null, r1, "가입 폼 UI", "IN_PROGRESS", frontend, "AI");
        long child = task(1, 1, t1, r1, "입력값 검사", "TODO", null, "MANUAL");
        long repoId = jdbcTemplate.queryForObject("""
                INSERT INTO github_repos (project_id, owner, name, access_token_enc, webhook_secret_enc, created_at)
                VALUES (?, 'groserylab', 'shop', 'x', 'y', now()) RETURNING github_repo_id
                """, Long.class, projectId);
        long prId = pullRequest(repoId, 38, "OPEN");
        pullRequest(repoId, 39, "OPEN");
        jdbcTemplate.update("INSERT INTO task_pull_requests (task_id, pull_request_id, link_type) VALUES (?, ?, 'AUTO')",
                t1, prId);

        detail(t1, frontend)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.label").value("T-01"))
                .andExpect(jsonPath("$.data.requirement.label").value("R-01"))
                .andExpect(jsonPath("$.data.changedByDecision").value(false))
                .andExpect(jsonPath("$.data.decision").doesNotExist())
                .andExpect(jsonPath("$.data.children[0].label").value("T-01-1"))
                .andExpect(jsonPath("$.data.github.connected").value(true))
                .andExpect(jsonPath("$.data.github.branch").value("feature/T-38"))
                .andExpect(jsonPath("$.data.github.pullRequests[0].number").value(38))
                .andExpect(jsonPath("$.data.github.pullRequests[0].commits", hasSize(0)))
                .andExpect(jsonPath("$.data.canComplete").value(false));
        detail(child, frontend)
                .andExpect(jsonPath("$.data.parent.label").value("T-01"))
                .andExpect(jsonPath("$.data.canComplete").value(true));
        list(frontend, "").andExpect(jsonPath("$.data.unlinkedPrCount").value(1));
        detail(t1, qa).andExpect(status().isForbidden());
        detail(-1, frontend).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_404_NOT_FOUND"));
    }

    // ---- TSK-05 수정

    @Test
    void 보낸_칸만_바꾸고_담당자가_바뀌면_알린다() throws Exception {
        long t1 = task(1, null, null, r1, "가입 폼 UI", "TODO", null, "AI");
        jdbcTemplate.update("UPDATE tasks SET period_confirmed = false WHERE task_id = ?", t1);

        update(t1, fullstack, "{\"assigneeId\": %d, \"endDate\": \"2026-10-25\"}".formatted(frontend.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignee.name").value("박도현"))
                .andExpect(jsonPath("$.data.role").value("FRONTEND"))
                .andExpect(jsonPath("$.data.endDate").value("2026-10-25"))
                .andExpect(jsonPath("$.data.periodConfirmed").value(true))
                .andExpect(jsonPath("$.data.title").value("가입 폼 UI"))
                .andExpect(jsonPath("$.data.status").value("TODO"));
        assertThat(notifications(frontend)).containsExactly("TASK_ASSIGNED");

        update(t1, fullstack, "{\"startDate\": \"2026-10-26\"}").andExpect(status().isBadRequest());
        update(t1, fullstack, "{}").andExpect(status().isBadRequest());
    }

    @Test
    void 연결_PR이_머지되지_않으면_완료할_수_없다() throws Exception {
        long t1 = task(1, null, null, r1, "가입 폼 UI", "IN_PROGRESS", frontend, "AI");
        long repoId = jdbcTemplate.queryForObject("""
                INSERT INTO github_repos (project_id, owner, name, access_token_enc, webhook_secret_enc, created_at)
                VALUES (?, 'groserylab', 'shop', 'x', 'y', now()) RETURNING github_repo_id
                """, Long.class, projectId);
        long prId = pullRequest(repoId, 38, "OPEN");
        jdbcTemplate.update("INSERT INTO task_pull_requests (task_id, pull_request_id, link_type) VALUES (?, ?, 'MANUAL')",
                t1, prId);

        update(t1, frontend, "{\"status\": \"DONE\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_409_PR_NOT_MERGED"));
        jdbcTemplate.update("UPDATE pull_requests SET state = 'MERGED' WHERE pull_request_id = ?", prId);
        update(t1, frontend, "{\"status\": \"DONE\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DONE"));
    }

    @Test
    void 상위_태스크를_바꾸면_번호를_다시_매기고_null이면_해제한다() throws Exception {
        long t1 = task(1, null, null, r1, "가입 폼 UI", "TODO", null, "AI");
        long t2 = task(2, null, null, r2, "입력값 검사", "TODO", null, "AI");

        update(t2, frontend, "{\"parentId\": %d}".formatted(t1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.label").value("T-01-1"));
        assertThat(jdbcTemplate.queryForObject("SELECT requirement_id FROM tasks WHERE task_id = ?", Long.class, t2))
                .isEqualTo(r1);
        update(t1, frontend, "{\"parentId\": %d}".formatted(t2)).andExpect(status().isBadRequest());

        update(t2, frontend, "{\"parentId\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.label").value("T-02"));
        update(t2, frontend, "{\"title\": \"제목만\"}")
                .andExpect(jsonPath("$.data.label").value("T-02"));
    }

    private long task(int taskNo, Integer subNo, Long parentId, Long requirementId, String title, String status,
                      User assignee, String createdVia) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO tasks (project_id, task_no, sub_no, parent_id, requirement_id, title, status, assignee_id,
                                   created_via, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now()) RETURNING task_id
                """, Long.class, projectId, taskNo, subNo, parentId, requirementId, title, status,
                assignee == null ? null : assignee.getId(), createdVia);
    }

    private long pullRequest(long repoId, int number, String state) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO pull_requests (github_repo_id, number, title, branch, author_login, state, url, updated_at)
                VALUES (?, ?, ?, ?, 'dohyun', ?, ?, now() - (? * interval '1 minute')) RETURNING pull_request_id
                """, Long.class, repoId, number, "PR " + number, "feature/T-" + number, state,
                "https://github.com/groserylab/shop/pull/" + number, number);
    }

    private void openIssue(long requirementId) {
        long issueId = jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, created_at, updated_at)
                VALUES (?, (SELECT COALESCE(MAX(issue_no), 0) + 1 FROM issues WHERE project_id = ?), '결제 수단',
                        'MANUAL', 'PLANNING', 'DISCUSSION', now(), now()) RETURNING issue_id
                """, Long.class, projectId, projectId);
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", issueId,
                requirementId);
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

    private List<String> notifications(User user) {
        return jdbcTemplate.queryForList("SELECT type FROM notifications WHERE user_id = ? AND team_id = ?",
                String.class, user.getId(), teamId);
    }

    private ResultActions list(User user, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/" + projectId + "/tasks" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions create(User user, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/projects/" + projectId + "/tasks")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions detail(long taskId, User user) throws Exception {
        return mockMvc.perform(get("/api/v1/tasks/" + taskId).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions update(long taskId, User user, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/tasks/" + taskId)
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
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
