package com.plint.domain.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.util.KstTime;
import com.plint.infra.mail.MailService;

/**
 * 면접 시간 (MAT-18 ~ 20). 대표가 헤더에서 고른 프로젝트(반찬앱) 기준으로 시간을 열고 지원자가 고름
 */
@SpringBootTest
@AutoConfigureMockMvc
class InterviewApiTest {

    private static final String DOMAIN = "@interview.test.plint";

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

    // 단계 변경 메일이 실제로 나가지 않게
    @MockitoBean
    private MailService mailService;

    private User owner;
    private User applicant;
    private long teamId;
    private long projectId;
    private long applicationId;
    // 내일 15:00 (한국 시간)
    private OffsetDateTime tomorrow3pm;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"), owner)).get("teamId").asLong();
        projectId = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, '반찬앱', now()) RETURNING project_id",
                Long.class, teamId);
        applicant = user("chaewon", "윤채원");
        jdbcTemplate.update("""
                INSERT INTO applicant_profiles (user_id, title, roles, is_default, created_at, updated_at)
                VALUES (?, '기본 프로필', '{QA}', true, now(), now())
                """, applicant.getId());
        long postId = data(perform(post("/api/v1/teams/" + teamId + "/job-posts").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"roles": [{"role": "QA", "headcount": 1}], "title": "QA 팀원 모집", "intro": "QA를 찾아요.", "stage": "PLANNING",
                         "periodStart": "%s", "periodEnd": "%s", "hoursPerWeek": 10, "workType": "ONLINE",
                         "skills": ["테스트 설계"], "hasInterview": true, "deadline": "%s", "publish": true}
                        """.formatted(today().plusDays(10), today().plusDays(40), today().plusDays(5))), owner))
                .get("postId").asLong();
        long roleId = jdbcTemplate.queryForObject("SELECT job_post_role_id FROM job_post_roles WHERE job_post_id = ?",
                Long.class, postId);
        applicationId = data(perform(post("/api/v1/job-posts/" + postId + "/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"postRoleId\": %d, \"consent\": true, \"submit\": true}".formatted(roleId)), applicant))
                .get("applicationId").asLong();
        tomorrow3pm = today().plusDays(1).atTime(15, 0).atZone(KstTime.ZONE).toOffsetDateTime();
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM events WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM job_posts WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 서류_합격자에게_시간을_열면_프로젝트_일정과_겹침을_알리고_고르면_면접_일정을_만든다() throws Exception {
        // 서류 합격 전에는 못 엶
        open(owner, projectId, tomorrow3pm).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_INVALID_STAGE"));
        stage("DOC_PASSED");
        jdbcTemplate.update("""
                INSERT INTO events (project_id, owner_id, title, visibility, start_date, end_date, start_time, end_time, created_at)
                VALUES (?, ?, '주간 회의', 'TEAM', ?, ?, '15:15', '16:00', now())
                """, projectId, owner.getId(), today().plusDays(1), today().plusDays(1));

        JsonNode opened = data(open(owner, projectId, tomorrow3pm, tomorrow3pm.plusDays(1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.slotIds.length()").value(2))
                .andExpect(jsonPath("$.data.warnings.length()").value(1))
                .andExpect(jsonPath("$.data.warnings[0].slotIndex").value(0))
                .andExpect(jsonPath("$.data.warnings[0].conflict").value("주간 회의")));
        long first = opened.get("slotIds").get(0).asLong();
        long second = opened.get("slotIds").get(1).asLong();

        perform(get("/api/v1/applications/" + applicationId + "/interview-slots"), owner).andExpect(status().isForbidden());
        perform(get("/api/v1/applications/" + applicationId + "/interview-slots"), applicant)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.slots[0].slotId").value(first))
                .andExpect(jsonPath("$.data.slots[0].startAt").value(today().plusDays(1) + "T15:00:00+09:00"))
                .andExpect(jsonPath("$.data.slots[0].status").value("OPEN"))
                .andExpect(jsonPath("$.data.selectedSlotId").doesNotExist());
        perform(get("/api/v1/me/applications"), applicant)
                .andExpect(jsonPath("$.data[0].action.kind").value("PICK_INTERVIEW"));

        long eventId = data(select(applicant, first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SELECTED"))).get("eventId").asLong();
        Map<String, Object> event = jdbcTemplate.queryForMap("""
                SELECT project_id, owner_id, title, visibility, start_date, start_time::text AS start_time,
                       end_time::text AS end_time, interview_slot_id FROM events WHERE event_id = ?
                """, eventId);
        assertThat(event).containsEntry("project_id", projectId).containsEntry("owner_id", owner.getId())
                .containsEntry("title", "면접 · 윤채원 (QA)").containsEntry("visibility", "TEAM")
                .containsEntry("start_time", "15:00:00").containsEntry("end_time", "15:30:00")
                .containsEntry("interview_slot_id", first);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM applications WHERE application_id = ?",
                String.class, applicationId)).isEqualTo("INTERVIEW");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE user_id = ? AND type = 'INTERVIEW_SELECTED'", Integer.class,
                owner.getId())).isEqualTo(1);

        perform(get("/api/v1/applications/" + applicationId + "/interview-slots"), applicant)
                .andExpect(jsonPath("$.data.selectedSlotId").value(first))
                .andExpect(jsonPath("$.data.slots[1].status").value("EXPIRED"));
        select(applicant, second).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_SLOT_ALREADY_TAKEN"));
        perform(get("/api/v1/job-posts/" + jdbcTemplate.queryForObject("""
                SELECT r.job_post_id FROM applications a JOIN job_post_roles r ON r.job_post_role_id = a.job_post_role_id
                WHERE a.application_id = ?""", Long.class, applicationId) + "/applications?status=INTERVIEW"), owner)
                .andExpect(jsonPath("$.data.items[0].interview.slotId").value(first));
        open(owner, projectId, tomorrow3pm.plusDays(2)).andExpect(status().isConflict());
    }

    @Test
    void 면접_시간_입력_검사와_지난_시간() throws Exception {
        stage("DOC_PASSED");
        open(applicant, projectId, tomorrow3pm).andExpect(status().isForbidden());
        open(owner, null, tomorrow3pm).andExpect(status().isBadRequest());
        User other = user("other", "남의대표");
        long otherTeam = data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"남의팀\"}"), other)).get("teamId").asLong();
        long otherTeamProject = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, '남의 프로젝트', now()) RETURNING project_id",
                Long.class, otherTeam);
        open(owner, otherTeamProject, tomorrow3pm).andExpect(status().isNotFound());
        open(owner, projectId, OffsetDateTime.now().minusHours(1)).andExpect(status().isBadRequest());
        perform(post("/api/v1/applications/" + applicationId + "/interview-slots").contentType(MediaType.APPLICATION_JSON)
                .content("{\"projectId\": %d, \"slots\": [\"%s\"], \"durationMin\": 20, \"mode\": \"ONLINE\", \"location\": \"링크\"}"
                        .formatted(projectId, tomorrow3pm)), owner)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("면접 길이는 30 · 45 · 60분 중에서 골라 주세요."));

        // 시작 시각이 지난 시간은 고를 수 없음
        long slotId = data(open(owner, projectId, tomorrow3pm)).get("slotIds").get(0).asLong();
        jdbcTemplate.update("UPDATE interview_slots SET start_at = now() - interval '1 hour' WHERE interview_slot_id = ?",
                slotId);
        perform(get("/api/v1/applications/" + applicationId + "/interview-slots"), applicant)
                .andExpect(jsonPath("$.data.slots[0].status").value("EXPIRED"));
        select(applicant, slotId).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("MATCH_410_SLOT_EXPIRED"));
        select(applicant, -1L).andExpect(status().isNotFound());
    }

    private void stage(String status) throws Exception {
        perform(patch("/api/v1/applications/" + applicationId + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"" + status + "\"}"), owner).andExpect(status().isOk());
    }

    private ResultActions open(User user, Long projectId, OffsetDateTime... starts) throws Exception {
        String slots = String.join(", ", java.util.Arrays.stream(starts)
                .map(start -> "\"" + start.truncatedTo(ChronoUnit.SECONDS) + "\"").toList());
        return perform(post("/api/v1/applications/" + applicationId + "/interview-slots")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"projectId\": %s, \"slots\": [%s], \"durationMin\": 30, \"mode\": \"ONLINE\", \"location\": \"https://meet.google.com/abc\"}"
                        .formatted(projectId, slots)), user);
    }

    private ResultActions select(User user, long slotId) throws Exception {
        return perform(post("/api/v1/interview-slots/" + slotId + "/select"), user);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, User user) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(user.getId())));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private static LocalDate today() {
        return LocalDate.now(KstTime.ZONE);
    }
}
