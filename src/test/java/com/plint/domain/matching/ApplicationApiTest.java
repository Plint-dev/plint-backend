package com.plint.domain.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.mail.MailSendException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.matching.service.ApplicationPurgeJob;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.util.KstTime;
import com.plint.infra.mail.MailService;

/**
 * 지원 (MAT-11 ~ 17). 팀: 대표 · 멤버. 팀 밖: 지원자(프로필 있음) · 프로필 없는 사람
 */
@SpringBootTest
@AutoConfigureMockMvc
class ApplicationApiTest {

    private static final String DOMAIN = "@apply.test.plint";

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
    private ApplicationPurgeJob applicationPurgeJob;

    @MockitoBean
    private MailService mailService;

    private User owner;
    private User member;
    private User applicant;
    private long teamId;
    private long postId;
    private long qaRoleId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"), owner)).get("teamId").asLong();
        member = user("member", "정민호");
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, false, false, 'ACTIVE', now(), now())
                """, teamId, member.getId());
        applicant = user("chaewon", "윤채원");
        jdbcTemplate.update("""
                INSERT INTO applicant_profiles (user_id, title, roles, skills, available_hours, work_type, portfolio_url,
                                                is_default, created_at, updated_at)
                VALUES (?, '기본 프로필', '{QA}', '{테스트 설계,Postman}', '주 10시간', 'ONLINE', 'https://notion.so/chaewon',
                        true, now(), now())
                """, applicant.getId());
        postId = data(perform(post("/api/v1/teams/" + teamId + "/job-posts").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"roles": [{"role": "QA", "headcount": 1}, {"role": "BACKEND", "headcount": 1}], "title": "QA · 백엔드 모집",
                         "intro": "기획을 함께 검수할 QA를 찾아요.", "stage": "PLANNING",
                         "periodStart": "%s", "periodEnd": "%s", "hoursPerWeek": 10, "workType": "ONLINE",
                         "skills": ["테스트 설계"], "questions": ["가장 기억에 남는 버그를 알려주세요."], "hasInterview": true,
                         "deadline": "%s", "publish": true}
                        """.formatted(today().plusDays(10), today().plusDays(40), today().plusDays(5))), owner))
                .get("postId").asLong();
        qaRoleId = jdbcTemplate.queryForObject(
                "SELECT job_post_role_id FROM job_post_roles WHERE job_post_id = ? AND role = 'QA'", Long.class, postId);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM application_notes WHERE author_id IN (" + users + ")");
            jdbcTemplate.update("DELETE FROM job_posts WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_invites WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    // ---- MAT-11 · 12 · 13

    @Test
    void 임시_저장했다가_제출하면_대표에게_알리고_내_지원_현황에_보인다() throws Exception {
        long draftId = data(apply(applicant, qaRoleId, false, false)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))).get("applicationId").asLong();
        // 임시 저장은 팀에 안 보임
        perform(get("/api/v1/applications/" + draftId), owner).andExpect(status().isNotFound());

        apply(applicant, qaRoleId, true, true)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.applicationId").value(draftId))
                .andExpect(jsonPath("$.data.status").value("APPLIED"));
        assertThat(notifications(owner, "NEW_APPLICANT")).hasSize(1);
        apply(applicant, qaRoleId, true, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_ALREADY_APPLIED"));

        perform(get("/api/v1/me/applications"), applicant)
                .andExpect(jsonPath("$.data[0].applicationId").value(draftId))
                .andExpect(jsonPath("$.data[0].teamName").value("그로서리랩"))
                .andExpect(jsonPath("$.data[0].title").value("QA · 백엔드 모집"))
                .andExpect(jsonPath("$.data[0].role").value("QA"))
                .andExpect(jsonPath("$.data[0].status").value("APPLIED"))
                .andExpect(jsonPath("$.data[0].action").doesNotExist());
        perform(get("/api/v1/job-posts/" + postId), applicant).andExpect(jsonPath("$.data.applied").value(true));

        // 면접 시간이 열리면 고르기
        jdbcTemplate.update("""
                INSERT INTO interview_slots (application_id, start_at, duration_min, mode, status)
                VALUES (?, now() + interval '3 days', 30, 'ONLINE', 'OPEN')
                """, draftId);
        perform(get("/api/v1/me/applications"), applicant)
                .andExpect(jsonPath("$.data[0].action.kind").value("PICK_INTERVIEW"))
                .andExpect(jsonPath("$.data[0].action.until").isString());

        // 취소하면 CANCELED로 남고(30일 뒤 삭제) 팀 목록에서 빠지며, 모집 중이면 다시 지원할 수 있음
        perform(delete("/api/v1/applications/" + draftId), member).andExpect(status().isNotFound());
        perform(delete("/api/v1/applications/" + draftId), applicant).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM applications WHERE application_id = ?",
                String.class, draftId)).isEqualTo("CANCELED");
        assertThat(purgeAfter(draftId)).isEqualTo(today().plusDays(30));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM interview_slots WHERE application_id = ?",
                String.class, draftId)).isEqualTo("EXPIRED");
        perform(get("/api/v1/me/applications"), applicant)
                .andExpect(jsonPath("$.data[0].status").value("CANCELED"))
                .andExpect(jsonPath("$.data[0].action").doesNotExist());
        perform(get("/api/v1/job-posts/" + postId + "/applications"), owner)
                .andExpect(jsonPath("$.data.counts.APPLIED").value(0));
        perform(get("/api/v1/applications/" + draftId), owner).andExpect(status().isNotFound());
        perform(delete("/api/v1/applications/" + draftId), applicant).andExpect(status().isConflict());
        apply(applicant, qaRoleId, true, true).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.applicationId").value(draftId))
                .andExpect(jsonPath("$.data.status").value("APPLIED"));
        assertThat(purgeAfter(draftId)).isNull();

        // 임시 저장만 한 지원은 취소하면 지움
        long backendRole = jdbcTemplate.queryForObject(
                "SELECT job_post_role_id FROM job_post_roles WHERE job_post_id = ? AND role = 'BACKEND'", Long.class, postId);
        long draftOnly = data(apply(applicant, backendRole, false, false)).get("applicationId").asLong();
        perform(delete("/api/v1/applications/" + draftOnly), applicant).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM applications WHERE application_id = ?",
                Integer.class, draftOnly)).isZero();
    }

    @Test
    void 지원_검사() throws Exception {
        User noProfile = user("noprofile", "프로필없음");
        apply(noProfile, qaRoleId, true, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MATCH_400_PROFILE_REQUIRED"));
        apply(applicant, qaRoleId, true, false).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MATCH_400_CONSENT_REQUIRED"));
        apply(applicant, -1L, true, true).andExpect(status().isBadRequest());
        apply(member, qaRoleId, true, true).andExpect(status().isBadRequest());   // 프로필 없음
        jdbcTemplate.update("""
                INSERT INTO applicant_profiles (user_id, title, roles, is_default, created_at, updated_at)
                VALUES (?, '기본 프로필', '{QA}', true, now(), now())
                """, member.getId());
        apply(member, qaRoleId, true, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_ALREADY_MEMBER"));
        perform(post("/api/v1/job-posts/" + postId + "/applications").contentType(MediaType.APPLICATION_JSON)
                .content("{\"postRoleId\": %d, \"answers\": [{\"index\": 2, \"answer\": \"없는 질문\"}], \"consent\": true, \"submit\": true}"
                        .formatted(qaRoleId)), applicant)
                .andExpect(status().isBadRequest());

        jdbcTemplate.update("UPDATE job_posts SET status = 'CLOSED' WHERE job_post_id = ?", postId);
        apply(applicant, qaRoleId, true, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_POST_CLOSED"));
    }

    // ---- MAT-14 · 15 · 16 · 17

    @Test
    void 팀은_지원자를_단계별로_보고_메모를_남기고_대표는_단계를_바꾼다() throws Exception {
        long applicationId = data(apply(applicant, qaRoleId, true, true)).get("applicationId").asLong();

        perform(get("/api/v1/job-posts/" + postId + "/applications"), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts.APPLIED").value(1))
                .andExpect(jsonPath("$.data.counts.REJECTED").value(0))
                .andExpect(jsonPath("$.data.items[0].name").value("윤채원"))
                .andExpect(jsonPath("$.data.items[0].role").value("QA"))
                .andExpect(jsonPath("$.data.items[0].skills", contains("테스트 설계", "Postman")))
                .andExpect(jsonPath("$.data.items[0].appliedAt").value(today().toString()))
                .andExpect(jsonPath("$.data.items[0].interview").doesNotExist());
        perform(get("/api/v1/job-posts/" + postId + "/applications"), applicant).andExpect(status().isForbidden());

        long noteId = data(perform(post("/api/v1/applications/" + applicationId + "/notes")
                .contentType(MediaType.APPLICATION_JSON).content("{\"body\": \"테스트 설계 경험이 탄탄함\"}"), member)
                .andExpect(status().isCreated())).get("noteId").asLong();
        perform(post("/api/v1/applications/" + applicationId + "/notes").contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\": \"나도\"}"), applicant).andExpect(status().isForbidden());

        // 이메일은 대표 · 본인만, 메모는 팀만
        perform(get("/api/v1/applications/" + applicationId), owner)
                .andExpect(jsonPath("$.data.profile.email").value("chaewon" + DOMAIN))
                .andExpect(jsonPath("$.data.profile.portfolioUrl").value("https://notion.so/chaewon"))
                .andExpect(jsonPath("$.data.answers[0].question").value("가장 기억에 남는 버그를 알려주세요."))
                .andExpect(jsonPath("$.data.answers[0].answer").value("재고가 돌아오지 않던 버그"))
                .andExpect(jsonPath("$.data.notes[0].noteId").value(noteId))
                .andExpect(jsonPath("$.data.notes[0].author").value("정민호"))
                .andExpect(jsonPath("$.data.appliedAt").isString());
        perform(get("/api/v1/applications/" + applicationId), member)
                .andExpect(jsonPath("$.data.profile.email").doesNotExist())
                .andExpect(jsonPath("$.data.notes.length()").value(1));
        perform(get("/api/v1/applications/" + applicationId), applicant)
                .andExpect(jsonPath("$.data.profile.email").value("chaewon" + DOMAIN))
                .andExpect(jsonPath("$.data.notes").isEmpty());

        // 단계: 대표만, 한 단계씩, 면접은 면접 시간을 연 뒤에만
        stage(member, applicationId, "DOC_PASSED").andExpect(status().isForbidden());
        stage(owner, applicationId, "APPLIED").andExpect(status().isBadRequest());
        stage(owner, applicationId, "INTERVIEW").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("순차적으로 전형 단계를 변경해 주세요."));
        stage(owner, applicationId, "DOC_PASSED").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.inviteId").doesNotExist())
                .andExpect(jsonPath("$.data.mailSent").value(true));
        verify(mailService).send(eq("chaewon" + DOMAIN), eq("[Plint] 그로서리랩 팀 서류 전형을 통과했어요"),
                anyString(), anyString());
        stage(owner, applicationId, "ACCEPTED").andExpect(status().isConflict());   // 면접 있는 공고라 면접 먼저
        stage(owner, applicationId, "INTERVIEW").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("면접 시간표를 먼저 설정해 주세요."));
        jdbcTemplate.update("""
                INSERT INTO interview_slots (application_id, start_at, duration_min, mode, status)
                VALUES (?, now() + interval '1 day', 30, 'ONLINE', 'OPEN')
                """, applicationId);
        stage(owner, applicationId, "INTERVIEW").andExpect(status().isOk());
        stage(owner, applicationId, "DOC_PASSED").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_INVALID_STAGE"));
        assertThat(notifications(applicant, "APPLICATION_STAGE")).hasSize(2);

        // 다른 계정이 이미 수락한 같은 이메일 초대는 링크가 안 열리므로 다시 쓰지 않음
        long acceptedByOther = jdbcTemplate.queryForObject("""
                INSERT INTO team_invites (team_id, email, jobs, fields, token, status, expires_at, created_at)
                VALUES (?, ?, '{DESIGN}', '{}', 'accepted-by-other-token', 'ACCEPTED', now() + interval '1 day', now())
                RETURNING team_invite_id
                """, Long.class, teamId, "chaewon" + DOMAIN);

        // 합격하면 팀 초대가 생기고, 내 지원 현황에 합류 토큰
        long inviteId = data(stage(owner, applicationId, "ACCEPTED").andExpect(status().isOk())).get("inviteId").asLong();
        Map<String, Object> invite = jdbcTemplate.queryForMap(
                "SELECT email, jobs::text AS jobs, status, token FROM team_invites WHERE team_invite_id = ?", inviteId);
        assertThat(inviteId).isNotEqualTo(acceptedByOther);
        assertThat(invite).containsEntry("email", "chaewon" + DOMAIN).containsEntry("jobs", "{QA}")
                .containsEntry("status", "SENT");
        // 합격 메일 한 통에 초대 수락 링크
        verify(mailService).send(eq("chaewon" + DOMAIN), eq("[Plint] 그로서리랩 팀에 합격했어요"),
                org.mockito.ArgumentMatchers.contains("/invite/" + invite.get("token")), anyString());
        perform(get("/api/v1/me/applications"), applicant)
                .andExpect(jsonPath("$.data[0].action.kind").value("JOIN_TEAM"))
                .andExpect(jsonPath("$.data[0].action.inviteToken").value(invite.get("token")));
        stage(owner, applicationId, "REJECTED").andExpect(status().isConflict());
        perform(delete("/api/v1/applications/" + applicationId), applicant).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_ALREADY_ACCEPTED"));
    }

    @Test
    void 메일을_못_보내도_단계는_바뀌고_mailSent가_false() throws Exception {
        long applicationId = data(apply(applicant, qaRoleId, true, true)).get("applicationId").asLong();
        doThrow(new MailSendException("fail")).when(mailService).send(anyString(), anyString(), anyString(), anyString());

        stage(owner, applicationId, "REJECTED").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.mailSent").value(false));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM applications WHERE application_id = ?",
                String.class, applicationId)).isEqualTo("REJECTED");
    }

    @Test
    void 불합격_지원서는_공고_마감과_불합격_중_늦은_날부터_30일_뒤에_지운다() throws Exception {
        long rejected = data(apply(applicant, qaRoleId, true, true)).get("applicationId").asLong();
        stage(owner, rejected, "REJECTED").andExpect(status().isOk());
        // 공고가 아직 열려 있으면 삭제 예정일 없음
        assertThat(purgeAfter(rejected)).isNull();

        perform(patch("/api/v1/job-posts/" + postId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"CLOSED\"}"), owner).andExpect(status().isOk());
        assertThat(purgeAfter(rejected)).isEqualTo(today().plusDays(30));

        applicationPurgeJob.purge();
        assertThat(purgeAfter(rejected)).isEqualTo(today().plusDays(30));
        jdbcTemplate.update("UPDATE applications SET purge_after = ? WHERE application_id = ?", today(), rejected);
        applicationPurgeJob.purge();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM applications WHERE application_id = ?",
                Integer.class, rejected)).isZero();
    }

    @Test
    void 지원할_때_고른_지원용_프로필을_보내고_안_고르면_기본_프로필을_보낸다() throws Exception {
        long other = jdbcTemplate.queryForObject("""
                INSERT INTO applicant_profiles (user_id, title, roles, skills, is_default, created_at, updated_at)
                VALUES (?, '디자인용', '{DESIGN}', '{Figma}', false, now(), now()) RETURNING profile_id
                """, Long.class, applicant.getId());
        perform(post("/api/v1/job-posts/" + postId + "/applications").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"postRoleId": %d, "answers": [{"index": 1, "answer": "답"}], "consent": true, "submit": true,
                         "profileId": %d}
                        """.formatted(qaRoleId, other)), applicant)
                .andExpect(status().isCreated());
        org.assertj.core.api.Assertions.assertThat(jdbcTemplate.queryForObject("""
                SELECT profile_snapshot ->> 'skills' FROM applications WHERE applicant_id = ? AND status <> 'DRAFT'
                """, String.class, applicant.getId())).contains("Figma");

        perform(post("/api/v1/job-posts/" + postId + "/applications").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"postRoleId": %d, "consent": true, "submit": false, "profileId": 999999999}
                        """.formatted(qaRoleId)), applicant)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MATCH_404_PROFILE_NOT_FOUND"));
    }

    private ResultActions apply(User user, long roleId, boolean submit, boolean consent) throws Exception {
        return perform(post("/api/v1/job-posts/" + postId + "/applications").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"postRoleId": %d, "answers": [{"index": 1, "answer": "재고가 돌아오지 않던 버그"}],
                         "consent": %s, "submit": %s}
                        """.formatted(roleId, consent, submit)), user);
    }

    private ResultActions stage(User user, long applicationId, String status) throws Exception {
        return perform(patch("/api/v1/applications/" + applicationId + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"" + status + "\"}"), user);
    }

    private LocalDate purgeAfter(long applicationId) {
        return jdbcTemplate.queryForObject("SELECT purge_after FROM applications WHERE application_id = ?",
                LocalDate.class, applicationId);
    }

    private List<String> notifications(User user, String type) {
        return jdbcTemplate.queryForList("SELECT payload::text FROM notifications WHERE user_id = ? AND type = ?",
                String.class, user.getId(), type);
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
