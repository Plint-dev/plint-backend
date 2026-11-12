package com.plint.domain.project;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 홈 조회(TEAM-20) 시안 필드 (#94): 요약 · 팀 진행 상황 · 다음 면접 · 결정할 이슈의 위치 · 의견 기다리는 사람 · 시작하기 기획서
 */
@SpringBootTest
@AutoConfigureMockMvc
class HomeFieldsTest {

    private static final String DOMAIN = "@homefields.test.plint";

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
    private long teamId;
    private long projectId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = objectMapper.readTree(mockMvc.perform(post("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")).andReturn().getResponse().getContentAsString())
                .get("data").get("teamId").asLong();
        projectId = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, '반찬앱', now()) RETURNING project_id",
                Long.class, teamId);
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
            jdbcTemplate.update("DELETE FROM events WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM job_posts WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM opinion_requests WHERE issue_id IN (" + issues + ")");
            jdbcTemplate.update("DELETE FROM issue_requirements WHERE issue_id IN (" + issues + ")");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN (" + requirements + ")");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_invites WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 홈에_요약_진행_상황_다음_면접_이슈_위치_시작하기_기획서를_보여_준다() throws Exception {
        User dev = user("dev", "박도현");
        User qa = user("qa", "오큐에이");
        User applicant = user("applicant", "김지원");
        long version = jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, file_name, status, created_by, created_at)
                VALUES (?, 1, 0, 'UPLOAD', '반찬앱 기획서.pdf', 'READY', ?, '2026-11-03 10:00+09') RETURNING document_version_id
                """, Long.class, projectId, owner.getId());
        long r1 = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                VALUES (?, 1, '{POLICY}', 'MUST', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, created_at)
                VALUES (?, ?, '2. 주문', '주문 취소는 픽업 2시간 전까지', now())
                """, r1, version);
        long open = issue(1, "DISCUSSION");
        issue(2, "APPLIED");
        issue(3, "REJECTED");
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", open, r1);
        long request = jdbcTemplate.queryForObject("""
                INSERT INTO opinion_requests (issue_id, requested_by, content, created_at)
                VALUES (?, ?, '의견 주세요', now()) RETURNING opinion_request_id
                """, Long.class, open, owner.getId());
        jdbcTemplate.update("INSERT INTO opinions (opinion_request_id, user_id, answered_at) VALUES (?, ?, NULL)",
                request, dev.getId());
        jdbcTemplate.update("INSERT INTO opinions (opinion_request_id, user_id, body, answered_at) VALUES (?, ?, '좋아요', now())",
                request, qa.getId());
        task(1, r1, "TODO");
        task(2, null, "DONE");
        task(3, null, "CANCELED");
        jdbcTemplate.update("""
                INSERT INTO team_invites (team_id, email, token, status, expires_at, created_at)
                VALUES (?, 'a@homefields.test.plint', gen_random_uuid()::text, 'SENT', now() + interval '3 days', now()),
                       (?, 'b@homefields.test.plint', gen_random_uuid()::text, 'SENT', now() + interval '3 days', now())
                """, teamId, teamId);

        long post = jdbcTemplate.queryForObject(
                "INSERT INTO job_posts (team_id, status, created_at) VALUES (?, 'OPEN', now()) RETURNING job_post_id",
                Long.class, teamId);
        long role = jdbcTemplate.queryForObject("""
                INSERT INTO job_post_roles (job_post_id, role, headcount) VALUES (?, 'BACKEND', 1) RETURNING job_post_role_id
                """, Long.class, post);
        long application = jdbcTemplate.queryForObject("""
                INSERT INTO applications (job_post_role_id, applicant_id, status, profile_snapshot, consent_at, created_at)
                VALUES (?, ?, 'INTERVIEW', '{"name": "김지원"}'::jsonb, now(), now()) RETURNING application_id
                """, Long.class, role, applicant.getId());
        long slot = jdbcTemplate.queryForObject("""
                INSERT INTO interview_slots (application_id, start_at, duration_min, mode, location, status, project_id)
                VALUES (?, '2099-01-05 14:00+09', 30, 'ONLINE', 'https://meet.example/abc', 'SELECTED', ?)
                RETURNING interview_slot_id
                """, Long.class, application, projectId);
        jdbcTemplate.update("""
                INSERT INTO events (project_id, owner_id, title, visibility, start_date, end_date, interview_slot_id,
                                    created_at)
                VALUES (?, ?, '면접', 'TEAM', '2099-01-05', '2099-01-05', ?, now())
                """, projectId, owner.getId(), slot);

        mockMvc.perform(get("/api/v1/projects/" + projectId + "/home").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.openIssues").value(1))
                .andExpect(jsonPath("$.data.summary.blockedTasks").value(1))
                .andExpect(jsonPath("$.data.summary.newOpinions").value(0))
                .andExpect(jsonPath("$.data.progress.resolvedIssues").value(2))
                .andExpect(jsonPath("$.data.progress.totalIssues").value(3))
                .andExpect(jsonPath("$.data.progress.doneTasks").value(1))
                .andExpect(jsonPath("$.data.progress.totalTasks").value(2))
                .andExpect(jsonPath("$.data.issuesToDecide[0].section").value("2. 주문"))
                .andExpect(jsonPath("$.data.issuesToDecide[0].waitingFor", contains("박도현")))
                .andExpect(jsonPath("$.data.onboarding.documentName").value("반찬앱 기획서.pdf"))
                .andExpect(jsonPath("$.data.onboarding.documentUploadedAt").value("2026-11-03"))
                .andExpect(jsonPath("$.data.onboarding.invitedCount").value(2))
                .andExpect(jsonPath("$.data.recruiting.nextInterview.startAt").value("2099-01-05T14:00:00+09:00"))
                .andExpect(jsonPath("$.data.recruiting.nextInterview.applicantName").value("김지원"))
                .andExpect(jsonPath("$.data.recruiting.nextInterview.role").value("BACKEND"))
                .andExpect(jsonPath("$.data.recruiting.nextInterview.mode").value("ONLINE"))
                .andExpect(jsonPath("$.data.recruiting.nextInterview.attendees", contains("한서윤")));
    }

    private long issue(int issueNo, String status) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, created_at, updated_at)
                VALUES (?, ?, '이슈', 'AI', 'POLICY', ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, issueNo, status);
    }

    private void task(int taskNo, Long requirementId, String status) {
        jdbcTemplate.update("""
                INSERT INTO tasks (project_id, task_no, requirement_id, title, status, created_via, created_at, updated_at)
                VALUES (?, ?, ?, '태스크', ?, 'AI', now(), now())
                """, projectId, taskNo, requirementId, status);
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
