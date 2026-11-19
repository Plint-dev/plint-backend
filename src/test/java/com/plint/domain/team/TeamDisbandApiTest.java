package com.plint.domain.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 팀 해체 (#176)
 */
@SpringBootTest
@AutoConfigureMockMvc
class TeamDisbandApiTest {

    private static final String DOMAIN = "@teamdisband.test.plint";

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
    private User member;
    private long teamId;
    private String teamName;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        var team = objectMapper.readTree(mockMvc.perform(post("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")).andReturn().getResponse().getContentAsString())
                .get("data");
        teamId = team.get("teamId").asLong();
        teamName = jdbcTemplate.queryForObject("SELECT name FROM teams WHERE team_id = ?", String.class, teamId);
        member = user("member", "개발자");
        addMember(member, true, "FRONTEND");
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM job_posts WHERE team_id = ?", id);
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
    void 대표_관리자가_이름을_맞게_보내면_해체하고_멤버에게_알린다() throws Exception {
        jdbcTemplate.update("""
                INSERT INTO team_invites (team_id, email, token, status, expires_at, created_at)
                VALUES (?, ?, 'disband-token', 'SENT', now() + interval '3 days', now())
                """, teamId, "invitee" + DOMAIN);

        disband(owner, " " + teamName + " ").andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForObject("SELECT deleted_at IS NOT NULL FROM teams WHERE team_id = ?",
                Boolean.class, teamId)).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM team_invites WHERE team_id = ?",
                String.class, teamId)).isEqualTo("CANCELED");
        assertThat(jdbcTemplate.queryForList("SELECT type FROM notifications WHERE user_id = ?", String.class,
                member.getId())).containsExactly("TEAM_DISBANDED");
        assertThat(jdbcTemplate.queryForList("SELECT type FROM notifications WHERE user_id = ?", String.class,
                owner.getId())).isEmpty();

        // 해체한 팀은 멤버가 아닌 것으로 보고, 내 팀 목록에서도 빠짐
        mockMvc.perform(get("/api/v1/teams/" + teamId).header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.teams[?(@.teamId == " + teamId + ")]").isEmpty());
    }

    @Test
    void 이름이_다르면_400_대표_관리자가_아니면_403() throws Exception {
        disband(owner, "다른 팀")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TEAM_400_NAME_MISMATCH"));
        disband(member, teamName).andExpect(status().isForbidden());
        disband(owner, "").andExpect(status().isBadRequest());

        assertThat(jdbcTemplate.queryForObject("SELECT deleted_at IS NULL FROM teams WHERE team_id = ?",
                Boolean.class, teamId)).isTrue();
    }

    private ResultActions disband(User user, String name) throws Exception {
        MockHttpServletRequestBuilder request = delete("/api/v1/teams/" + teamId)
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(java.util.Map.of("name", name)));
        return mockMvc.perform(request);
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
