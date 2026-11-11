package com.plint.domain.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

@SpringBootTest
@AutoConfigureMockMvc
class MemberApiTest {

    private static final String DOMAIN = "@member.test.plint";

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
    private long ownerMemberId;

    // 대표(기획)가 만든 팀: 기획 관리자는 대표 1명
    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        String body = mockMvc.perform(post("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"그로서리랩\"}"))
                .andReturn().getResponse().getContentAsString();
        teamId = objectMapper.readTree(body).get("data").get("teamId").asLong();
        ownerMemberId = objectMapper.readTree(body).get("data").get("memberId").asLong();
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (SELECT project_id FROM projects WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (SELECT project_id FROM projects WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 멤버_목록은_대표_관리자_제안자_순이고_대표에게만_동작을_알려준다() throws Exception {
        User backend = user("backend", "정민호");
        long backendId = addMember(backend, true, "BACKEND");
        User frontend = user("frontend", "박도현");
        long frontendId = addMember(frontend, false, "FRONTEND");

        list(owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(3)))
                .andExpect(jsonPath("$.data[0].memberId").value(ownerMemberId))
                .andExpect(jsonPath("$.data[0].role").value("OWNER"))
                .andExpect(jsonPath("$.data[0].actions", contains("EDIT_JOBS")))
                .andExpect(jsonPath("$.data[1].memberId").value(backendId))
                .andExpect(jsonPath("$.data[1].role").value("ADMIN"))
                .andExpect(jsonPath("$.data[1].actions", contains("EDIT_JOBS", "TRANSFER_OWNER")))
                .andExpect(jsonPath("$.data[1].blocked").value("LAST_JOB_ADMIN"))
                .andExpect(jsonPath("$.data[2].memberId").value(frontendId))
                .andExpect(jsonPath("$.data[2].name").value("박도현"))
                .andExpect(jsonPath("$.data[2].role").value("PROPOSER"))
                .andExpect(jsonPath("$.data[2].actions", contains("EDIT_JOBS", "GRANT_ADMIN", "REMOVE")));

        list(frontend)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].actions").doesNotExist())
                .andExpect(jsonPath("$.data[1].blocked").doesNotExist());
    }

    @Test
    void 팀_밖의_사람은_목록을_볼_수_없다() throws Exception {
        list(user("outsider", "외부인"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_403_NOT_MEMBER"));
    }

    @Test
    void 대표가_직무_분야를_바꾼다() throws Exception {
        long memberId = addMember(user("member", "김민지"), false, "FRONTEND");

        perform(owner, patch(memberUrl(memberId)), "{\"jobs\": [\"DESIGN\", \"FRONTEND\"], \"fields\": [\"UX\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobs", contains("FRONTEND", "DESIGN")))
                .andExpect(jsonPath("$.data.fields", contains("UX")));

        // 보내지 않은 칸은 그대로
        perform(owner, patch(memberUrl(memberId)), "{\"fields\": [\"TECH\"]}")
                .andExpect(jsonPath("$.data.jobs", contains("FRONTEND", "DESIGN")))
                .andExpect(jsonPath("$.data.fields", contains("TECH")));
    }

    @Test
    void 마지막_기획_관리자의_직무에서_기획을_빼면_409() throws Exception {
        perform(owner, patch(memberUrl(ownerMemberId)), "{\"jobs\": [\"QA\"]}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_LAST_JOB_ADMIN"));
    }

    @Test
    void 대표가_아니면_멤버를_바꿀_수_없다() throws Exception {
        User admin = user("admin", "관리자");
        addMember(admin, true, "PLANNER");
        long memberId = addMember(user("member", "김민지"), false, "FRONTEND");

        perform(admin, patch(memberUrl(memberId)), "{\"jobs\": [\"QA\"]}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
        action(admin, put(memberUrl(memberId) + "/admin")).andExpect(status().isForbidden());
    }

    @Test
    void 관리자로_지정하고_해제하면_알림이_간다() throws Exception {
        User member = user("member", "김민지");
        long memberId = addMember(member, false, "QA");

        action(owner, put(memberUrl(memberId) + "/admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("ADMIN"));
        action(owner, delete(memberUrl(memberId) + "/admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("PROPOSER"));

        assertThat(notifications(member, "ADMIN_CHANGED")).isEqualTo(2);
    }

    @Test
    void 대표와_직무의_마지막_관리자는_해제할_수_없다() throws Exception {
        long backendId = addMember(user("backend", "정민호"), true, "BACKEND");

        action(owner, delete(memberUrl(ownerMemberId) + "/admin"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_CANNOT_REVOKE_OWNER"));
        action(owner, delete(memberUrl(backendId) + "/admin"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_LAST_JOB_ADMIN"));

        // 다른 개발 관리자가 생기면 해제할 수 있음
        addMember(user("frontend", "박도현"), true, "FRONTEND");
        action(owner, delete(memberUrl(backendId) + "/admin")).andExpect(status().isOk());
    }

    @Test
    void 관리자에게_대표를_넘기면_나는_관리자가_된다() throws Exception {
        User admin = user("admin", "정민호");
        long adminId = addMember(admin, true, "PLANNER");

        perform(owner, post("/api/v1/teams/" + teamId + "/owner"), "{\"memberId\": " + adminId + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownerMemberId").value(adminId))
                .andExpect(jsonPath("$.data.myRole").value("ADMIN"));

        assertThat(notifications(admin, "OWNER_TRANSFERRED")).isEqualTo(1);
        // 이제 새 대표만 대표 기능을 씀
        list(admin).andExpect(jsonPath("$.data[0].memberId").value(adminId))
                .andExpect(jsonPath("$.data[0].role").value("OWNER"))
                .andExpect(jsonPath("$.data[1].role").value("ADMIN"));
        list(owner).andExpect(jsonPath("$.data[0].actions").doesNotExist());
        action(owner, put(memberUrl(adminId) + "/admin")).andExpect(status().isForbidden());
    }

    @Test
    void 조회_순서와_상관없이_대표를_넘길_수_있다() throws Exception {
        long adminId = addMember(user("admin", "정민호"), true, "PLANNER");
        // 대표 행을 다시 써서 표의 뒤로 보냄 → 멤버 조회 때 새 대표가 될 사람이 먼저 나옴
        jdbcTemplate.update("UPDATE team_members SET joined_at = joined_at WHERE team_id = ? AND is_owner", teamId);

        perform(owner, post("/api/v1/teams/" + teamId + "/owner"), "{\"memberId\": " + adminId + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownerMemberId").value(adminId));
    }

    @Test
    void 대표가_동시에_두_명에게_위임해도_한_번만_넘어간다() throws Exception {
        long firstId = addMember(user("first", "첫째"), true, "PLANNER");
        long secondId = addMember(user("second", "둘째"), true, "PLANNER");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (long targetId : List.of(firstId, secondId)) {
                results.add(executor.submit(() -> {
                    start.await();
                    return perform(owner, post("/api/v1/teams/" + teamId + "/owner"), "{\"memberId\": " + targetId + "}")
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(10, TimeUnit.SECONDS));
            }
            // 먼저 넘긴 쪽만 성공하고, 나중 요청은 이미 대표가 아니라서 403
            assertThat(statuses).containsExactlyInAnyOrder(200, 403);
        } finally {
            executor.shutdownNow();
        }
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM team_members WHERE team_id = ? AND is_owner",
                Long.class, teamId)).isEqualTo(1);
    }

    @Test
    void 관리자가_아닌_멤버에게는_대표를_넘길_수_없다() throws Exception {
        long memberId = addMember(user("member", "김민지"), false, "PLANNER");

        perform(owner, post("/api/v1/teams/" + teamId + "/owner"), "{\"memberId\": " + memberId + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_TARGET_NOT_ADMIN"));
    }

    @Test
    void 내보내면_맡던_진행_중인_일의_담당자를_비운다() throws Exception {
        User member = user("member", "김민지");
        long memberId = addMember(member, false, "BACKEND");
        long projectId = project();
        issue(projectId, 1, "DISCUSSION", member);
        issue(projectId, 2, "APPLIED", member);
        task(projectId, 1, "IN_PROGRESS", member);
        task(projectId, 2, "DONE", member);

        action(owner, delete(memberUrl(memberId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value(memberId))
                .andExpect(jsonPath("$.data.unassignedIssues").value(1))
                .andExpect(jsonPath("$.data.unassignedTasks").value(1));

        list(member).andExpect(status().isForbidden());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tasks WHERE assignee_id = ?", Long.class, member.getId()))
                .isEqualTo(1);
    }

    @Test
    void 대표와_직무의_마지막_관리자는_내보낼_수_없다() throws Exception {
        long backendId = addMember(user("backend", "정민호"), true, "BACKEND");

        action(owner, delete(memberUrl(ownerMemberId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_OWNER_MUST_TRANSFER"));
        action(owner, delete(memberUrl(backendId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_LAST_JOB_ADMIN"));
    }

    @Test
    void 팀을_나간다() throws Exception {
        User member = user("member", "김민지");
        addMember(member, false, "QA");

        action(member, delete("/api/v1/teams/" + teamId + "/members/me")).andExpect(status().isOk());

        list(member).andExpect(status().isForbidden());
        list(owner).andExpect(jsonPath("$.data", hasSize(1)));
    }

    @Test
    void 대표와_직무의_마지막_관리자는_나갈_수_없다() throws Exception {
        User backend = user("backend", "정민호");
        addMember(backend, true, "BACKEND");

        action(owner, delete("/api/v1/teams/" + teamId + "/members/me"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_OWNER_MUST_TRANSFER"));
        action(backend, delete("/api/v1/teams/" + teamId + "/members/me"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_LAST_JOB_ADMIN"));
    }

    @Test
    void 다른_팀의_멤버는_다룰_수_없다() throws Exception {
        User other = user("other", "다른대표");
        long otherMemberId = objectMapper.readTree(mockMvc.perform(post("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, bearer(other))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getContentAsString()).get("data").get("memberId").asLong();

        action(owner, put(memberUrl(otherMemberId) + "/admin"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_404_MEMBER_NOT_FOUND"));
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private long addMember(User user, boolean isAdmin, String... jobs) {
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, ?, false, 'ACTIVE', now(), now()) RETURNING team_member_id
                """, Long.class, teamId, user.getId(), isAdmin);
        for (String job : jobs) {
            jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, ?)", memberId, job);
        }
        return memberId;
    }

    private long project() {
        return jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, '프로젝트', now()) RETURNING project_id",
                Long.class, teamId);
    }

    private void issue(long projectId, int no, String status, User assignee) {
        jdbcTemplate.update("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, assignee_id, created_at, updated_at)
                VALUES (?, ?, '이슈', 'MANUAL', 'DEV', ?, ?, now(), now())
                """, projectId, no, status, assignee.getId());
    }

    private void task(long projectId, int no, String status, User assignee) {
        jdbcTemplate.update("""
                INSERT INTO tasks (project_id, task_no, title, status, assignee_id, created_via, created_at, updated_at)
                VALUES (?, ?, '태스크', ?, ?, 'MANUAL', now(), now())
                """, projectId, no, status, assignee.getId());
    }

    private long notifications(User user, String type) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND type = ?",
                Long.class, user.getId(), type);
    }

    private String memberUrl(long memberId) {
        return "/api/v1/teams/" + teamId + "/members/" + memberId;
    }

    private String bearer(User user) {
        return "Bearer " + jwtTokenProvider.createAccessToken(user.getId());
    }

    private ResultActions list(User user) throws Exception {
        return action(user, get("/api/v1/teams/" + teamId + "/members"));
    }

    private ResultActions action(User user, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions perform(User user, MockHttpServletRequestBuilder request, String body) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
