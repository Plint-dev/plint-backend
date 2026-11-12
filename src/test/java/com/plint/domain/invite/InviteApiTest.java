package com.plint.domain.invite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.invite.service.InviteExpiryJob;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.mail.MailService;

@SpringBootTest
@AutoConfigureMockMvc
class InviteApiTest {

    private static final String DOMAIN = "@invite.test.plint";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private InviteExpiryJob inviteExpiryJob;

    @MockitoBean
    private MailService mailService;

    @Value("${frontend.url}")
    private String frontendUrl;

    private User owner;
    private long teamId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("seoyun", "한서윤");
        teamId = objectMapper.readTree(mockMvc.perform(post("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"그로서리랩\"}"))
                .andReturn().getResponse().getContentAsString()).get("data").get("teamId").asLong();
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM notifications WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_invites WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
        Set<String> keys = redisTemplate.keys("invite:*");
        if (!keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    // ===== 초대 만들기 (TEAM-11) =====

    @Test
    void 이메일로_초대하면_메일을_보내고_링크를_준다() throws Exception {
        invite(owner, "{\"email\": \"Jiwoo" + DOMAIN + "\", \"jobs\": [\"QA\"], \"fields\": [\"UX\"], \"sendMail\": true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.inviteId").isNumber())
                .andExpect(jsonPath("$.data.inviteUrl", startsWith(frontendUrl + "/invite/")))
                .andExpect(jsonPath("$.data.expiresAt", endsWith("+09:00")));

        verify(mailService).send(eq("jiwoo" + DOMAIN), eq("[Plint] 한서윤님이 그로서리랩 팀에 초대했어요"), anyString(), anyString());
    }

    @Test
    void 메일_없이_링크만_만들_수_있다() throws Exception {
        invite(owner, "{\"sendMail\": true}").andExpect(status().isCreated());

        verify(mailService, never()).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void 메일을_못_보내면_초대도_만들지_않는다() throws Exception {
        doThrow(new MailSendException("fail")).when(mailService).send(anyString(), anyString(), anyString(), anyString());

        invite(owner, "{\"email\": \"jiwoo" + DOMAIN + "\", \"sendMail\": true}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("INVITE_503_MAIL_SEND_FAILED"));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM team_invites WHERE team_id = ?", Long.class, teamId))
                .isZero();
    }

    @Test
    void 대표_관리자만_초대한다() throws Exception {
        User member = user("member", "김민지");
        addMember(member);

        invite(member, emailInvite("jiwoo"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
    }

    @Test
    void 이미_멤버이거나_초대_중인_이메일은_409() throws Exception {
        User member = user("member", "김민지");
        addMember(member);
        invite(owner, emailInvite("member"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_ALREADY_MEMBER"));

        invite(owner, emailInvite("jiwoo")).andExpect(status().isCreated());
        invite(owner, emailInvite("JIWOO"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITE_409_PENDING"));
    }

    // ===== 초대받는 쪽 (AUTH-10 · 11 · 12) =====

    @Test
    void 초대_링크_정보는_로그인_없이_본다() throws Exception {
        String token = token(invite(owner, "{\"email\": \"jiwoo" + DOMAIN + "\", \"jobs\": [\"QA\"], \"fields\": [\"UX\"], \"sendMail\": false}"));

        mockMvc.perform(get("/api/v1/invites/" + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.teamName").value("그로서리랩"))
                .andExpect(jsonPath("$.data.invitedBy").value("한서윤"))
                .andExpect(jsonPath("$.data.email").value("jiwoo" + DOMAIN))
                .andExpect(jsonPath("$.data.jobs", contains("QA")))
                .andExpect(jsonPath("$.data.fields", contains("UX")))
                .andExpect(jsonPath("$.data.accountExists").value(false));

        user("jiwoo", "김지우");
        mockMvc.perform(get("/api/v1/invites/" + token)).andExpect(jsonPath("$.data.accountExists").value(true));
        mockMvc.perform(get("/api/v1/invites/unknown"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INVITE_404_NOT_FOUND"));
    }

    @Test
    void 수락하면_승인_대기가_되고_대표가_승인하면_멤버가_된다() throws Exception {
        User jiwoo = user("jiwoo", "김지우");
        JsonNode created = data(invite(owner, "{\"email\": \"jiwoo" + DOMAIN + "\", \"jobs\": [\"QA\"], \"fields\": [\"UX\"], \"sendMail\": false}"));
        String token = tokenOf(created);
        long inviteId = created.get("inviteId").asLong();

        accept(jiwoo, token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.teamId").value(teamId))
                .andExpect(jsonPath("$.data.memberStatus").value("PENDING_APPROVAL"));
        // 승인 전에는 팀 기능을 못 씀
        mockMvc.perform(get("/api/v1/teams/" + teamId).header(HttpHeaders.AUTHORIZATION, bearer(jiwoo)))
                .andExpect(status().isForbidden());
        assertThat(notifications(owner, "MEMBER_PENDING")).isEqualTo(1);

        teamAction(owner, inviteId, "approve")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").isNumber())
                .andExpect(jsonPath("$.data.memberStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.role").value("PROPOSER"));
        verify(mailService).send(eq("jiwoo" + DOMAIN), eq("[Plint] 그로서리랩 팀 합류가 승인됐어요"), anyString(), anyString());
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, bearer(jiwoo)))
                .andExpect(jsonPath("$.data.teams[0].teamId").value(teamId))
                .andExpect(jsonPath("$.data.teams[0].jobs", contains("QA")));
        assertThat(jdbcTemplate.queryForObject("SELECT fields[1] FROM team_members WHERE team_id = ? AND user_id = ?",
                String.class, teamId, jiwoo.getId())).isEqualTo("UX");
    }

    @Test
    void 초대받은_이메일과_다른_계정은_수락할_수_없다() throws Exception {
        String token = token(invite(owner, emailInvite("jiwoo")));
        User other = user("other", "다른사람");

        accept(other, token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVITE_403_EMAIL_MISMATCH"));
    }

    @Test
    void 링크만_만든_초대는_처음_수락한_한_사람만_쓴다() throws Exception {
        String token = token(invite(owner, "{\"sendMail\": false}"));
        User first = user("first", "첫째");
        User second = user("second", "둘째");

        accept(first, token).andExpect(status().isOk());
        accept(second, token)
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("INVITE_410_EXPIRED"));
        // 수락한 사람 이메일이 초대에 채워져 목록에 보임
        list(owner).andExpect(jsonPath("$.data[0].email").value("first" + DOMAIN));
    }

    @Test
    void 이미_멤버면_수락할_수_없다() throws Exception {
        User member = user("member", "김민지");
        addMember(member);
        String token = token(invite(owner, "{\"sendMail\": false}"));

        accept(member, token)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEAM_409_ALREADY_MEMBER"));
    }

    @Test
    void 승인_요청은_1시간에_한_번만_다시_보낸다() throws Exception {
        User jiwoo = user("jiwoo", "김지우");
        String token = token(invite(owner, emailInvite("jiwoo")));
        accept(jiwoo, token);

        OffsetDateTime first = OffsetDateTime.parse(data(remind(jiwoo, token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nextAvailableAt", endsWith("+09:00"))))
                .get("nextAvailableAt").asString());
        OffsetDateTime limited = OffsetDateTime.parse(data(remind(jiwoo, token)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("INVITE_429_TOO_MANY_REQUESTS"))
                .andExpect(jsonPath("$.data.nextAvailableAt", endsWith("+09:00"))))
                .get("nextAvailableAt").asString());
        // 429의 nextAvailableAt은 처음 보낸 시각 + 1시간 (성공 응답과 같은 시각)
        assertThat(Duration.between(first, limited).abs()).isLessThan(Duration.ofSeconds(5));
        assertThat(notifications(owner, "MEMBER_PENDING")).isEqualTo(2);
    }

    @Test
    void 수락하지_않은_사람은_승인_요청을_보낼_수_없다() throws Exception {
        user("jiwoo", "김지우");
        String token = token(invite(owner, emailInvite("jiwoo")));
        User other = user("other", "다른사람");

        remind(other, token)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INVITE_404_NOT_FOUND"));
    }

    // ===== 만료 · 다시 보내기 · 취소 · 거절 (TEAM-12~16) =====

    @Test
    void 만료된_초대는_쓸_수_없고_다시_보내면_살아난다() throws Exception {
        User jiwoo = user("jiwoo", "김지우");
        JsonNode created = data(invite(owner, emailInvite("jiwoo")));
        String token = tokenOf(created);
        long inviteId = created.get("inviteId").asLong();
        expire(inviteId);

        mockMvc.perform(get("/api/v1/invites/" + token))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("INVITE_410_EXPIRED"));
        accept(jiwoo, token).andExpect(status().isGone());
        list(owner)
                .andExpect(jsonPath("$.data[0].status").value("EXPIRED"))
                .andExpect(jsonPath("$.data[0].daysLeft").doesNotExist());

        teamAction(owner, inviteId, "resend")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SENT"));
        list(owner)
                .andExpect(jsonPath("$.data[0].status").value("SENT"))
                .andExpect(jsonPath("$.data[0].daysLeft").value(3));
        accept(jiwoo, token).andExpect(status().isOk());
    }

    @Test
    void 만료_배치는_초대를_만료로_바꾸고_대표에게_알린다() throws Exception {
        long inviteId = data(invite(owner, emailInvite("jiwoo"))).get("inviteId").asLong();
        expire(inviteId);

        inviteExpiryJob.expire();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM team_invites WHERE team_invite_id = ?",
                String.class, inviteId)).isEqualTo("EXPIRED");
        assertThat(notifications(owner, "INVITE_EXPIRED")).isEqualTo(1);
    }

    @Test
    void 목록은_수락_전_승인_대기_만료만_보여준다() throws Exception {
        User jiwoo = user("jiwoo", "김지우");
        accept(jiwoo, token(invite(owner, emailInvite("jiwoo"))));
        invite(owner, emailInvite("minsu"));
        long canceled = data(invite(owner, emailInvite("canceled"))).get("inviteId").asLong();
        teamDelete(owner, canceled);

        list(owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].email").value("minsu" + DOMAIN))
                .andExpect(jsonPath("$.data[0].status").value("SENT"))
                .andExpect(jsonPath("$.data[1].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data[1].daysLeft").doesNotExist());
    }

    @Test
    void 취소한_초대는_쓸_수_없고_승인_대기는_취소_대신_거절한다() throws Exception {
        JsonNode created = data(invite(owner, emailInvite("jiwoo")));
        teamDelete(owner, created.get("inviteId").asLong()).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/invites/" + tokenOf(created))).andExpect(status().isGone());

        User minsu = user("minsu", "이민수");
        JsonNode accepted = data(invite(owner, emailInvite("minsu")));
        accept(minsu, tokenOf(accepted));
        teamDelete(owner, accepted.get("inviteId").asLong())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITE_409_ALREADY_ACCEPTED"));
    }

    @Test
    void 승인_메일을_못_보내도_승인은_된다() throws Exception {
        User jiwoo = user("jiwoo", "김지우");
        JsonNode created = data(invite(owner, emailInvite("jiwoo")));
        accept(jiwoo, tokenOf(created));
        doThrow(new MailSendException("fail")).when(mailService).send(anyString(), anyString(), anyString(), anyString());

        teamAction(owner, created.get("inviteId").asLong(), "approve")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberStatus").value("ACTIVE"));
        assertThat(memberStatus(jiwoo)).isEqualTo("ACTIVE");
    }

    @Test
    void 거절하면_승인_대기에서_빠지고_다시_초대받아_들어올_수_있다() throws Exception {
        User jiwoo = user("jiwoo", "김지우");
        JsonNode first = data(invite(owner, emailInvite("jiwoo")));
        accept(jiwoo, tokenOf(first));

        teamAction(owner, first.get("inviteId").asLong(), "reject")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        assertThat(memberStatus(jiwoo)).isEqualTo("REMOVED");

        JsonNode second = data(invite(owner, emailInvite("jiwoo")));
        accept(jiwoo, tokenOf(second)).andExpect(status().isOk());
        teamAction(owner, second.get("inviteId").asLong(), "approve").andExpect(status().isOk());
        assertThat(memberStatus(jiwoo)).isEqualTo("ACTIVE");
    }

    @Test
    void 수락_전_초대는_승인할_수_없다() throws Exception {
        long inviteId = data(invite(owner, emailInvite("jiwoo"))).get("inviteId").asLong();

        teamAction(owner, inviteId, "approve")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITE_409_NOT_ACCEPTED"));
    }

    @Test
    void 다른_팀의_초대는_다룰_수_없다() throws Exception {
        long inviteId = data(invite(owner, emailInvite("jiwoo"))).get("inviteId").asLong();
        User otherOwner = user("other", "다른대표");
        long otherTeamId = objectMapper.readTree(mockMvc.perform(post("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, bearer(otherOwner))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getContentAsString()).get("data").get("teamId").asLong();

        mockMvc.perform(post("/api/v1/teams/" + otherTeamId + "/invites/" + inviteId + "/resend")
                        .header(HttpHeaders.AUTHORIZATION, bearer(otherOwner)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INVITE_404_NOT_FOUND"));
    }

    @Test
    void Google_로그인을_만료된_초대로_시작하면_410() throws Exception {
        long inviteId = data(invite(owner, emailInvite("jiwoo"))).get("inviteId").asLong();
        String token = jdbcTemplate.queryForObject("SELECT token FROM team_invites WHERE team_invite_id = ?", String.class, inviteId);
        expire(inviteId);

        mockMvc.perform(get("/api/v1/auth/oauth2/google/authorize").param("inviteToken", token))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("INVITE_410_EXPIRED"));
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private void addMember(User user) {
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, false, false, 'ACTIVE', now(), now())
                """, teamId, user.getId());
    }

    private void expire(long inviteId) {
        jdbcTemplate.update("UPDATE team_invites SET expires_at = now() - interval '1 minute' WHERE team_invite_id = ?", inviteId);
    }

    private String emailInvite(String localPart) {
        return "{\"email\": \"" + localPart + DOMAIN + "\", \"sendMail\": false}";
    }

    private String bearer(User user) {
        return "Bearer " + jwtTokenProvider.createAccessToken(user.getId());
    }

    private ResultActions invite(User user, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/teams/" + teamId + "/invites")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions list(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/teams/" + teamId + "/invites").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions teamAction(User user, long inviteId, String action) throws Exception {
        return mockMvc.perform(post("/api/v1/teams/" + teamId + "/invites/" + inviteId + "/" + action)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions teamDelete(User user, long inviteId) throws Exception {
        return mockMvc.perform(delete("/api/v1/teams/" + teamId + "/invites/" + inviteId)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions accept(User user, String token) throws Exception {
        return mockMvc.perform(post("/api/v1/invites/" + token + "/accept").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions remind(User user, String token) throws Exception {
        return mockMvc.perform(post("/api/v1/invites/" + token + "/remind").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private String token(ResultActions result) throws Exception {
        return tokenOf(data(result));
    }

    private String tokenOf(JsonNode created) {
        String url = created.get("inviteUrl").asString();
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private long notifications(User user, String type) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND type = ?",
                Long.class, user.getId(), type);
    }

    private String memberStatus(User user) {
        return jdbcTemplate.queryForObject("SELECT status FROM team_members WHERE team_id = ? AND user_id = ?",
                String.class, teamId, user.getId());
    }
}
