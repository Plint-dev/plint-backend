package com.plint.domain.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

@SpringBootTest
@AutoConfigureMockMvc
class TeamApiTest {

    private static final String DOMAIN = "@team.test.plint";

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

    @BeforeEach
    void setUp() {
        cleanUp();
        owner = user("seoyun", "한서윤");
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        jdbcTemplate.update("DELETE FROM document_versions WHERE created_by IN (" + users + ")");
        for (Long teamId : teamIds) {
            jdbcTemplate.update("DELETE FROM job_posts WHERE team_id = ?", teamId);
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", teamId);
            jdbcTemplate.update("DELETE FROM team_invites WHERE team_id = ?", teamId);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", teamId);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", teamId);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 이름_직무를_비우면_이름의_팀_기획으로_만든다() throws Exception {
        createTeam(owner, "{}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("한서윤의 팀"))
                .andExpect(jsonPath("$.data.role").value("OWNER"))
                .andExpect(jsonPath("$.data.next").value("UPLOAD_DOCUMENT"));

        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.teams[0].isOwner").value(true))
                .andExpect(jsonPath("$.data.teams[0].jobs", contains("PLANNER")));
    }

    @Test
    void 이름_직무_다음_화면을_지정해_만든다() throws Exception {
        createTeam(owner, """
                {"name": " 그로서리랩 ", "jobs": ["BACKEND"], "next": "WRITE_JOB_POST"}
                """)
                .andExpect(jsonPath("$.data.name").value("그로서리랩"))
                .andExpect(jsonPath("$.data.next").value("WRITE_JOB_POST"));
    }

    @Test
    void 팀을_만들_때_팀_도메인을_정할_수_있다() throws Exception {
        long teamId = teamId(createTeam(owner, "{\"emailDomain\": \" @Company.CO.KR \"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.emailDomain").value("company.co.kr")));

        getTeam(owner, teamId).andExpect(jsonPath("$.data.emailDomain").value("company.co.kr"));
        createTeam(owner, "{\"emailDomain\": \"\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.emailDomain").doesNotExist());
    }

    @Test
    void 공용_메일_도메인은_팀_도메인으로_쓸_수_없다() throws Exception {
        createTeam(owner, "{\"emailDomain\": \"gmail.com\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TEAM_400_PUBLIC_EMAIL_DOMAIN"));
        createTeam(owner, "{\"emailDomain\": \"@Naver.com\"}")
                .andExpect(jsonPath("$.code").value("TEAM_400_PUBLIC_EMAIL_DOMAIN"));
        createTeam(owner, "{\"emailDomain\": \"not a domain\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));

        long teamId = teamId(createTeam(owner, "{}"));
        update(owner, teamId, "emailDomain", "kakao.com")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TEAM_400_PUBLIC_EMAIL_DOMAIN"));
    }

    @Test
    void 대표_관리자만_팀_도메인을_바꾸거나_비운다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        User admin = user("admin", "관리자");
        addMember(teamId, admin, true);

        update(owner, teamId, "emailDomain", "company.com")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.emailDomain").value("company.com"));
        update(admin, teamId, "emailDomain", "other.com")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
        // 다른 칸만 바꾸면 도메인은 그대로
        update(owner, teamId, "name", "새 이름").andExpect(jsonPath("$.data.emailDomain").value("company.com"));

        update(owner, teamId, "emailDomain", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.emailDomain").doesNotExist());
        getTeam(owner, teamId).andExpect(jsonPath("$.data.emailDomain").doesNotExist());
    }

    @Test
    void 팀_도메인을_비우면_메일_없는_링크_초대는_취소된다() throws Exception {
        long teamId = teamId(createTeam(owner, "{\"emailDomain\": \"company.com\"}"));
        inviteRaw(teamId, null);
        inviteRaw(teamId, "jiwoo@company.com");

        update(owner, teamId, "emailDomain", "").andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForList("SELECT status FROM team_invites WHERE team_id = ? ORDER BY team_invite_id",
                String.class, teamId)).containsExactly("CANCELED", "SENT");
    }

    @Test
    void 회원_이름이_길어도_기본_팀_이름은_50자_안에_맞춘다() throws Exception {
        User longName = user("longname", "가".repeat(50));

        createTeam(longName, "{}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("가".repeat(46) + "…의 팀"));
    }

    @Test
    void 팀_이름이_50자를_넘으면_400() throws Exception {
        createTeam(owner, "{\"name\": \"" + "가".repeat(51) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
    }

    @Test
    void 팀_정보는_멤버만_본다() throws Exception {
        long teamId = teamId(createTeam(owner, "{\"name\": \"그로서리랩\"}"));
        User outsider = user("outsider", "김민지");

        getTeam(owner, teamId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("그로서리랩"))
                .andExpect(jsonPath("$.data.logoUrl").doesNotExist())
                .andExpect(jsonPath("$.data.memberCount").value(1));
        getTeam(outsider, teamId)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_403_NOT_MEMBER"));
    }

    @Test
    void 대표_관리자만_팀_이름을_바꾼다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        User admin = user("admin", "관리자");
        addMember(teamId, admin, true);

        update(owner, teamId, "name", "새 이름")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("새 이름"));
        update(admin, teamId, "name", "다른 이름")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
        update(owner, teamId, "name", "  ")
                .andExpect(status().isBadRequest());
        update(owner, teamId, "removeLogo", "true")
                .andExpect(status().isOk());
    }

    @Test
    void 로고를_올리면_임시_링크로_보여_주고_지우면_비운다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

        uploadLogo(teamId, new MockMultipartFile("logo", "logo.png", "image/png", png))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.logoUrl").isNotEmpty());
        getTeam(owner, teamId)
                .andExpect(jsonPath("$.data.logoUrl").isNotEmpty());
        assertThat(jdbcTemplate.queryForObject("SELECT logo_key FROM teams WHERE team_id = ?", String.class, teamId))
                .startsWith("teams/" + teamId + "/logo-").endsWith(".png");

        update(owner, teamId, "removeLogo", "true")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.logoUrl").doesNotExist());
    }

    @Test
    void 이미지가_아닌_로고는_400() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));

        uploadLogo(teamId, new MockMultipartFile("logo", "fake.png", "image/png", "%PDF-1.7".getBytes()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TEAM_400_INVALID_LOGO"));
    }

    @Test
    void 회사_색상을_저장하고_빈_값이면_기본_색으로() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));

        update(owner, teamId, "brandColor", "#D14B4B")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.brandColor").value("#d14b4b"));
        getTeam(owner, teamId)
                .andExpect(jsonPath("$.data.brandColor").value("#d14b4b"));
        update(owner, teamId, "brandColor", "red")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TEAM_400_INVALID_BRAND_COLOR"));
        update(owner, teamId, "brandColor", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.brandColor").doesNotExist());
    }

    @Test
    void 프로젝트_목록은_최근순이고_최신_버전을_보여_준다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        long old = project(teamId, "옛 프로젝트", LocalDateTime.now().minusDays(1));
        long recent = project(teamId, "새 프로젝트", LocalDateTime.now());
        version(old, 1, 0);
        version(old, 2, 0);
        version(old, 2, 1);

        mockMvc.perform(get("/api/v1/teams/{teamId}/projects", teamId).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].projectId").value(recent))
                .andExpect(jsonPath("$.data[0].latestVersion").doesNotExist())
                .andExpect(jsonPath("$.data[1].projectId").value(old))
                .andExpect(jsonPath("$.data[1].latestVersion").value("v2.1"));
    }

    @Test
    void 대표_관리자_홈에는_시작하기와_결정할_이슈_칸이_있다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        long projectId = project(teamId, "쇼핑몰", LocalDateTime.now());
        version(projectId, 1, 0);

        home(owner, projectId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.headline.kind").value("NONE"))
                .andExpect(jsonPath("$.data.onboarding.show").value(true))
                .andExpect(jsonPath("$.data.onboarding.done", contains("DOCUMENT")))
                .andExpect(jsonPath("$.data.versionCheck.remaining").value(0))
                .andExpect(jsonPath("$.data.issuesToDecide").isArray())
                .andExpect(jsonPath("$.data.myTasks").doesNotExist())
                .andExpect(jsonPath("$.data.recruiting").doesNotExist());
    }

    @Test
    void 시작하기를_다_하면_숨긴다() throws Exception {
        long teamId = teamId(createTeam(owner, "{\"name\": \"그로서리랩\"}"));
        long projectId = project(teamId, "쇼핑몰", LocalDateTime.now());
        version(projectId, 1, 0);
        addMember(teamId, user("member", "멤버"), false);

        home(owner, projectId)
                .andExpect(jsonPath("$.data.onboarding.show").value(false))
                .andExpect(jsonPath("$.data.onboarding.done", contains("DOCUMENT", "INVITE", "TEAM_NAME")));
    }

    @Test
    void 팀_이름을_한_번_정하면_기본_이름으로_되돌려도_팀_이름_단계는_끝난_것이다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        long projectId = project(teamId, "쇼핑몰", LocalDateTime.now());
        version(projectId, 1, 0);

        update(owner, teamId, "name", "그로서리랩").andExpect(status().isOk());
        update(owner, teamId, "name", "한서윤의 팀").andExpect(status().isOk());

        home(owner, projectId)
                .andExpect(jsonPath("$.data.onboarding.done", contains("DOCUMENT", "TEAM_NAME")));
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.teams[0].isTeamNamed").value(true))
                .andExpect(jsonPath("$.data.teams[0].hasInvited").value(false));
    }

    @Test
    void 기본_이름_그대로면_팀_이름_단계는_남아_있다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        long projectId = project(teamId, "쇼핑몰", LocalDateTime.now());
        version(projectId, 1, 0);

        home(owner, projectId)
                .andExpect(jsonPath("$.data.onboarding.done", contains("DOCUMENT")));
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.teams[0].isTeamNamed").value(false));
    }

    @Test
    void 제안자_홈에는_기획_변경_안내가_나온다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        long projectId = project(teamId, "쇼핑몰", LocalDateTime.now());
        User proposer = user("proposer", "제안자");
        addMember(teamId, proposer, false);
        jdbcTemplate.update("""
                INSERT INTO notifications (user_id, team_id, type, payload, created_at)
                VALUES (?, ?, 'DECISION_DONE', '{"label": "I-04", "text": "2단계 인증은 결제할 때만"}'::jsonb, now())
                """, proposer.getId(), teamId);

        home(proposer, projectId)
                .andExpect(jsonPath("$.data.headline.kind").value("PLAN_CHANGED"))
                .andExpect(jsonPath("$.data.headline.count").value(1))
                .andExpect(jsonPath("$.data.changeNotice.label").value("I-04"))
                .andExpect(jsonPath("$.data.onboarding.show").value(false))
                .andExpect(jsonPath("$.data.issuesToDecide").doesNotExist())
                .andExpect(jsonPath("$.data.versionCheck").doesNotExist());
    }

    @Test
    void 모집_중인_공고가_있으면_모집_현황이_나온다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        long projectId = project(teamId, "쇼핑몰", LocalDateTime.now());
        jdbcTemplate.update("INSERT INTO job_posts (team_id, status, created_at) VALUES (?, 'OPEN', now())", teamId);

        home(owner, projectId)
                .andExpect(jsonPath("$.data.recruiting.openPosts").value(1))
                .andExpect(jsonPath("$.data.recruiting.newApplicants").value(0));
    }

    @Test
    void 다른_팀_프로젝트나_없는_프로젝트의_홈은_볼_수_없다() throws Exception {
        long teamId = teamId(createTeam(owner, "{}"));
        long projectId = project(teamId, "쇼핑몰", LocalDateTime.now());
        User outsider = user("outsider", "김민지");

        home(outsider, projectId)
                .andExpect(jsonPath("$.code").value("TEAM_403_NOT_MEMBER"));
        home(owner, -1L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PROJECT_404_NOT_FOUND"));
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private void addMember(long teamId, User user, boolean isAdmin) {
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, created_at)
                VALUES (?, ?, ?, false, 'ACTIVE', now())
                """, teamId, user.getId(), isAdmin);
    }

    private long project(long teamId, String name, LocalDateTime createdAt) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, ?, ?) RETURNING project_id",
                Long.class, teamId, name, createdAt);
    }

    private void version(long projectId, int major, int minor) {
        jdbcTemplate.update("""
                INSERT INTO document_versions (project_id, major, minor, source, status, created_by, created_at)
                VALUES (?, ?, ?, 'UPLOAD', 'READY', ?, now())
                """, projectId, major, minor, owner.getId());
    }

    private String bearer(User user) {
        return "Bearer " + jwtTokenProvider.createAccessToken(user.getId());
    }

    private ResultActions createTeam(User user, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void inviteRaw(long teamId, String email) {
        jdbcTemplate.update("""
                INSERT INTO team_invites (team_id, email, token, status, expires_at, created_at)
                VALUES (?, ?, gen_random_uuid()::text, 'SENT', now() + interval '3 days', now())
                """, teamId, email);
    }

    private long teamId(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString())
                .get("data").get("teamId").asLong();
    }

    private ResultActions getTeam(User user, long teamId) throws Exception {
        return mockMvc.perform(get("/api/v1/teams/{teamId}", teamId).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions uploadLogo(long teamId, MockMultipartFile logo) throws Exception {
        return mockMvc.perform(multipart(HttpMethod.PATCH, "/api/v1/teams/{teamId}", teamId)
                .file(logo)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private ResultActions update(User user, long teamId, String param, String value) throws Exception {
        return mockMvc.perform(multipart(HttpMethod.PATCH, "/api/v1/teams/{teamId}", teamId)
                .param(param, value)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions home(User user, long projectId) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/{projectId}/home", projectId)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }
}
