package com.plint.domain.notification;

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
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 홈 내 요청 건 (NOTI-03, #147)
 */
@SpringBootTest
@AutoConfigureMockMvc
class HomeRequestsTest {

    private static final String DOMAIN = "@homerequests.test.plint";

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
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 이_프로젝트의_안_읽은_요청만_최신순으로_보여_주고_열면_사라진다() throws Exception {
        long opinion = notify("OPINION_REQUESTED", projectId, "{\"issueId\": 5, \"label\": \"I-05\", \"title\": \"픽업 시간\", \"projectId\": %d}", "2026-11-17 10:00+09");
        long assigned = notify("ISSUE_ASSIGNED", projectId, "{\"issueId\": 6, \"label\": \"I-06\", \"title\": \"결제 수단\", \"projectId\": %d}", "2026-11-17 11:00+09");
        long update = notify("TASK_UPDATE_CREATED", projectId, "{\"batchId\": 3, \"projectId\": %d, \"trigger\": \"DECISION\", \"counts\": {\"add\": 2, \"modify\": 1, \"delete\": 0}}", "2026-11-17 12:00+09");
        // 다른 프로젝트 · 요청이 아닌 종류 · 이미 읽은 것은 빠짐
        notify("OPINION_REQUESTED", otherProjectId, "{\"issueId\": 7, \"label\": \"I-01\", \"title\": \"다른\", \"projectId\": %d}", "2026-11-17 13:00+09");
        notify("DECISION_DONE", projectId, "{\"issueId\": 8, \"label\": \"I-08\", \"title\": \"결정\", \"projectId\": %d}", "2026-11-17 13:00+09");
        long read = notify("ISSUE_ASSIGNED", projectId, "{\"issueId\": 9, \"label\": \"I-09\", \"title\": \"읽음\", \"projectId\": %d}", "2026-11-17 13:00+09");
        jdbcTemplate.update("UPDATE notifications SET read_at = now() WHERE notification_id = ?", read);

        requests("")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.items[*].notificationId", contains((int) update, (int) assigned, (int) opinion)))
                .andExpect(jsonPath("$.data.items[0].kind").value("TASK_UPDATE"))
                .andExpect(jsonPath("$.data.items[0].description").value("추가 2 · 수정 1 · 삭제 0"))
                .andExpect(jsonPath("$.data.items[0].link.screen").value("TASK_UPDATE"))
                .andExpect(jsonPath("$.data.items[1].kind").value("ISSUE_ASSIGNED"))
                .andExpect(jsonPath("$.data.items[1].description").value("I-06 결제 수단"))
                .andExpect(jsonPath("$.data.items[2].kind").value("OPINION_REQUEST"))
                .andExpect(jsonPath("$.data.items[2].title").value("I-05 픽업 시간에 의견 요청이 왔어요"))
                .andExpect(jsonPath("$.data.items[2].link.issueId").value(5));
        requests("?size=1").andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.items.length()").value(1));

        // 열면 알림 읽음으로 사라짐
        mockMvc.perform(post("/api/v1/me/notifications/read")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [" + opinion + "]}"))
                .andExpect(status().isOk());
        requests("").andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void 팀_밖_사람은_403_size가_틀리면_400() throws Exception {
        mockMvc.perform(get("/api/v1/projects/" + projectId + "/home/requests")
                        .header(HttpHeaders.AUTHORIZATION, bearer(user("outsider", "외부인"))))
                .andExpect(status().isForbidden());
        requests("?size=0").andExpect(status().isBadRequest());
        requests("?size=51").andExpect(status().isBadRequest());
    }

    private long notify(String type, long project, String payload, String createdAt) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO notifications (user_id, team_id, type, payload, created_at)
                VALUES (?, ?, ?, CAST(? AS jsonb), CAST(? AS timestamptz)) RETURNING notification_id
                """, Long.class, owner.getId(), teamId, type, payload.formatted(project), createdAt);
    }

    private ResultActions requests(String query) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/" + projectId + "/home/requests" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private long project(String name) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, ?, now()) RETURNING project_id",
                Long.class, teamId, name);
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
