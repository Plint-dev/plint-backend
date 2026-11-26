package com.plint.domain.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 프로젝트 이름 바꾸기 · 숨김 · 숨김 해제 · 삭제 (#176)
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProjectManageApiTest {

    private static final String DOMAIN = "@projectmanage.test.plint";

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
    private NotificationRepository notificationRepository;

    private User owner;
    private long teamId;
    private long projectId;
    private long otherProjectId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = objectMapper.readTree(mockMvc.perform(post("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")).andReturn().getResponse().getContentAsString())
                .get("data").get("teamId").asLong();
        projectId = project("반찬앱");
        otherProjectId = project("배달앱");
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 숨긴_프로젝트는_목록에서_빠지고_includeHidden이면_hidden으로_보인다() throws Exception {
        perform(put("/api/v1/projects/" + projectId + "/hidden"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hidden").value(true));

        perform(get("/api/v1/teams/" + teamId + "/projects"), owner)
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].projectId").value(otherProjectId))
                .andExpect(jsonPath("$.data[0].hidden").value(false));
        perform(get("/api/v1/teams/" + teamId + "/projects?includeHidden=true"), owner)
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.projectId == " + projectId + ")].hidden").value(true));
    }

    @Test
    void 숨긴_프로젝트는_읽기만_되고_바꾸는_요청은_409_다시_보이면_풀린다() throws Exception {
        perform(put("/api/v1/projects/" + projectId + "/hidden"), owner).andExpect(status().isOk());

        perform(get("/api/v1/projects/" + projectId + "/home"), owner).andExpect(status().isOk());
        perform(post("/api/v1/projects/" + projectId + "/issues").contentType(MediaType.APPLICATION_JSON)
                .content("{}"), owner)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROJECT_409_HIDDEN"));
        perform(put("/api/v1/projects/" + projectId + "/hidden"), owner)
                .andExpect(jsonPath("$.code").value("PROJECT_409_ALREADY_HIDDEN"));

        perform(delete("/api/v1/projects/" + projectId + "/hidden"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hidden").value(false));
        // 숨김 해제하면 막지 않음 (제목이 없어 400)
        perform(post("/api/v1/projects/" + projectId + "/issues").contentType(MediaType.APPLICATION_JSON)
                .content("{}"), owner)
                .andExpect(status().isBadRequest());
        perform(delete("/api/v1/projects/" + projectId + "/hidden"), owner)
                .andExpect(jsonPath("$.code").value("PROJECT_409_NOT_HIDDEN"));
    }

    @Test
    void 숨긴_프로젝트의_알림은_저장하지_않는다() throws Exception {
        perform(put("/api/v1/projects/" + projectId + "/hidden"), owner).andExpect(status().isOk());

        notificationRepository.save(owner.getId(), teamId, "NEW_ISSUE", Map.of("projectId", projectId, "issueId", 1));
        notificationRepository.save(owner.getId(), teamId, "NEW_ISSUE",
                Map.of("projectId", otherProjectId, "issueId", 2));

        assertThat(jdbcTemplate.queryForList(
                "SELECT (payload ->> 'projectId')::bigint FROM notifications WHERE user_id = ?", Long.class,
                owner.getId())).containsExactly(otherProjectId);
    }

    @Test
    void 이름이_맞아야_삭제되고_삭제한_프로젝트는_404() throws Exception {
        perform(delete("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"배달앱\"}"), owner)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PROJECT_400_NAME_MISMATCH"));

        perform(delete("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"  반찬앱 \"}"), owner)
                .andExpect(status().isOk());

        perform(get("/api/v1/projects/" + projectId + "/home"), owner).andExpect(status().isNotFound());
        perform(put("/api/v1/projects/" + projectId + "/hidden"), owner).andExpect(status().isNotFound());
        perform(get("/api/v1/teams/" + teamId + "/projects?includeHidden=true"), owner)
                .andExpect(jsonPath("$.data.length()").value(1));
        assertThat(jdbcTemplate.queryForObject("SELECT deleted_at IS NOT NULL FROM projects WHERE project_id = ?",
                Boolean.class, projectId)).isTrue();
    }

    @Test
    void 이름을_바꾸면_앞뒤_공백을_지우고_목록에_보인다() throws Exception {
        perform(patch("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"  반찬앱 2 \"}"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("반찬앱 2"));

        perform(get("/api/v1/teams/" + teamId + "/projects"), owner)
                .andExpect(jsonPath("$.data[?(@.projectId == " + projectId + ")].name").value("반찬앱 2"));
    }

    @Test
    void 같은_팀에_같은_이름이_있으면_409_자기_이름의_대소문자만_바꾸는_건_된다() throws Exception {
        perform(patch("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\" 배달앱 \"}"), owner)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROJECT_409_NAME_DUPLICATED"));

        // 숨긴 프로젝트 이름도 겹치면 막음
        perform(put("/api/v1/projects/" + otherProjectId + "/hidden"), owner).andExpect(status().isOk());
        perform(patch("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"배달앱\"}"), owner)
                .andExpect(status().isConflict());

        long english = project("Plint");
        perform(patch("/api/v1/projects/" + english).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"PLINT\"}"), owner)
                .andExpect(status().isOk());
        perform(patch("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"plint\"}"), owner)
                .andExpect(jsonPath("$.code").value("PROJECT_409_NAME_DUPLICATED"));
    }

    @Test
    void 빈_이름이나_100자_넘는_이름은_400() throws Exception {
        perform(patch("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"   \"}"), owner)
                .andExpect(status().isBadRequest());
        perform(patch("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + "가".repeat(101) + "\"}"), owner)
                .andExpect(status().isBadRequest());
    }

    @Test
    void 관리자_기획자가_아니면_숨기거나_삭제할_수_없다() throws Exception {
        User developer = user("dev", "개발자");
        addMember(developer, true, "FRONTEND");
        User planner = user("planner", "기획자");
        addMember(planner, false, "PLANNER");

        perform(put("/api/v1/projects/" + projectId + "/hidden"), developer).andExpect(status().isForbidden());
        perform(put("/api/v1/projects/" + projectId + "/hidden"), planner).andExpect(status().isForbidden());
        perform(patch("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"새 이름\"}"), developer)
                .andExpect(status().isForbidden());
        perform(delete("/api/v1/projects/" + projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"반찬앱\"}"), planner)
                .andExpect(status().isForbidden());
        perform(put("/api/v1/projects/" + projectId + "/hidden"), user("outsider", "외부인"))
                .andExpect(status().isForbidden());
    }

    private ResultActions perform(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, User user)
            throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private long project(String name) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, ?, now()) RETURNING project_id",
                Long.class, teamId, name);
    }

    private void addMember(User user, boolean isAdmin, String... jobs) {
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, ?, false, 'ACTIVE', now(), now()) RETURNING team_member_id
                """, Long.class, teamId, user.getId(), isAdmin);
        for (String job : jobs) {
            jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, ?)", memberId, job);
        }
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
