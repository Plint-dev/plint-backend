package com.plint.domain.project;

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
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 홈 대시보드 통계 (TEAM-21, #146)
 */
@SpringBootTest
@AutoConfigureMockMvc
class HomeStatsTest {

    private static final String DOMAIN = "@homestats.test.plint";
    // 2026-11-09(월) ~ 11-15(일)
    private static final String WEEK = "2026-11-12";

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
    private long otherProjectId;
    private int issueNo;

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
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM decisions WHERE issue_id IN (SELECT issue_id FROM issues WHERE project_id IN ("
                    + projects + "))");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 이번_주_팀_전체_새_이슈와_프로젝트의_새_이슈_해결_수를_날짜별로_준다() throws Exception {
        // 월요일: 프로젝트 2건 + 다른 프로젝트 8건 → 팀 10건(이슈 많은 날)
        issue(projectId, "DISCUSSION", "2026-11-09 10:00+09", null);
        issue(projectId, "DISCUSSION", "2026-11-09 23:30+09", null);
        for (int i = 0; i < 8; i++) {
            issue(otherProjectId, "DISCUSSION", "2026-11-09 11:00+09", null);
        }
        // 수요일에 생겨 금요일에 결정됨
        long decided = issue(projectId, "APPLIED", "2026-11-11 09:00+09", "2026-11-13 15:00+09");
        jdbcTemplate.update("""
                INSERT INTO decisions (issue_id, result, reason, decided_by, decided_at)
                VALUES (?, 'APPROVED', '이유', ?, '2026-11-13 15:00+09')
                """, decided, owner.getId());
        // 지난주 · 다음 주
        issue(projectId, "CLOSED", "2026-11-04 10:00+09", "2026-11-05 10:00+09");
        issue(projectId, "DISCUSSION", "2026-11-16 00:10+09", null);

        stats("?date=" + WEEK)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.weekStart").value("2026-11-09"))
                .andExpect(jsonPath("$.data.weekEnd").value("2026-11-15"))
                .andExpect(jsonPath("$.data.team.days.length()").value(7))
                .andExpect(jsonPath("$.data.team.days[0].created").value(10))
                .andExpect(jsonPath("$.data.team.days[0].busy").value(true))
                .andExpect(jsonPath("$.data.team.days[2].created").value(1))
                .andExpect(jsonPath("$.data.team.days[2].busy").value(false))
                .andExpect(jsonPath("$.data.team.total").value(11))
                .andExpect(jsonPath("$.data.team.previousTotal").value(1))
                .andExpect(jsonPath("$.data.team.busyThreshold").value(10))
                .andExpect(jsonPath("$.data.project.days[0].created").value(2))
                .andExpect(jsonPath("$.data.project.days[4].resolved").value(1))
                .andExpect(jsonPath("$.data.project.createdTotal").value(3))
                .andExpect(jsonPath("$.data.project.resolvedTotal").value(1))
                .andExpect(jsonPath("$.data.project.previousCreatedTotal").value(1))
                .andExpect(jsonPath("$.data.project.previousResolvedTotal").value(1))
                .andExpect(jsonPath("$.data.project.open").value(3));
    }

    @Test
    void 날짜를_안_보내면_이번_주_팀_밖_사람은_403_날짜_형식이_틀리면_400() throws Exception {
        stats("").andExpect(status().isOk()).andExpect(jsonPath("$.data.team.days.length()").value(7));
        mockMvc.perform(get("/api/v1/projects/" + projectId + "/home/stats")
                        .header(HttpHeaders.AUTHORIZATION, bearer(user("outsider", "외부인"))))
                .andExpect(status().isForbidden());
        stats("?date=11-12").andExpect(status().isBadRequest());
    }

    private ResultActions stats(String query) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/" + projectId + "/home/stats" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private long project(String name) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, ?, now()) RETURNING project_id",
                Long.class, teamId, name);
    }

    private long issue(long project, String status, String createdAt, String updatedAt) {
        issueNo++;
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, created_at, updated_at)
                VALUES (?, ?, '이슈', 'MANUAL', 'POLICY', ?, CAST(? AS timestamptz), CAST(? AS timestamptz))
                RETURNING issue_id
                """, Long.class, project, issueNo, status, createdAt, updatedAt == null ? createdAt : updatedAt);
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
