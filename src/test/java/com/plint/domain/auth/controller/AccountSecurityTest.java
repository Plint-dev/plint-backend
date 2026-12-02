package com.plint.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.Set;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.RefreshTokenCookie;

/**
 * 계정 보안 (AUTH-17 ~ 19, #151 · AUTH-22, #226): 로그인한 기기 · 기기 로그아웃 · 계정 삭제 · 비밀번호 변경
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccountSecurityTest {

    private static final String EMAIL = "secure@security.test.plint";
    private static final String PASSWORD = "plint1234";
    private static final String MAC_CHROME =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36";
    private static final String IPHONE_SAFARI =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private User user;

    @BeforeEach
    void setUp() {
        cleanUp();
        user = User.createWithEmail(EMAIL, passwordEncoder.encode(PASSWORD), "보안");
        user.verifyEmail(LocalDateTime.now());
        user = userRepository.save(user);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%@security.test.plint' OR email LIKE 'deleted-%@deleted.plint.invalid'";
        jdbcTemplate.update("DELETE FROM team_members WHERE team_id IN (SELECT team_id FROM teams WHERE name LIKE 'sec-%')");
        jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN (SELECT team_member_id FROM team_members WHERE user_id IN (" + users + "))");
        jdbcTemplate.update("DELETE FROM team_members WHERE user_id IN (" + users + ")");
        jdbcTemplate.update("DELETE FROM teams WHERE name LIKE 'sec-%'");
        jdbcTemplate.update("DELETE FROM users WHERE user_id IN (" + users + ")");
        Set<String> keys = redisTemplate.keys("auth:*");
        if (!keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Test
    void 로그인하지_않으면_기기_API는_401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/sessions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("COMMON_401_UNAUTHORIZED"));
        mockMvc.perform(delete("/api/v1/auth/sessions").param("others", "true"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/auth/sessions/{sessionId}", "anything"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 기기마다_세션이_생기고_지금_기기를_표시한다() throws Exception {
        Login mac = login(MAC_CHROME);
        Login phone = login(IPHONE_SAFARI);

        sessions(phone)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.current == true)].device").value("Safari · iOS"))
                .andExpect(jsonPath("$.data[?(@.current == false)].device").value("Chrome · macOS"));
        // 맥에서 재발급하면 그 기기가 가장 최근
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie(RefreshTokenCookie.NAME, mac.refresh())))
                .andExpect(status().isOk());
        sessions(phone).andExpect(jsonPath("$.data[0].device").value("Chrome · macOS"));
    }

    @Test
    void 다른_기기를_로그아웃하면_그_기기는_재발급할_수_없다() throws Exception {
        Login mac = login(MAC_CHROME);
        Login phone = login(IPHONE_SAFARI);
        String macSession = objectMapper.readTree(sessions(phone).andReturn().getResponse().getContentAsString())
                .get("data").findValues("sessionId").stream()
                .map(node -> node.asString())
                .filter(id -> !id.equals(currentSession(phone)))
                .findFirst().orElseThrow();

        mockMvc.perform(delete("/api/v1/auth/sessions/" + macSession).header(HttpHeaders.AUTHORIZATION, phone.bearer())
                        .cookie(phone.cookie()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        refresh(mac).andExpect(status().isUnauthorized());
        refresh(phone).andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/auth/sessions/nope").header(HttpHeaders.AUTHORIZATION, phone.bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AUTH_404_SESSION_NOT_FOUND"));
    }

    @Test
    void 다른_기기_전부_로그아웃은_지금_기기만_남기고_모든_기기는_쿠키까지_지운다() throws Exception {
        Login mac = login(MAC_CHROME);
        Login other = login(MAC_CHROME);
        Login phone = login(IPHONE_SAFARI);

        mockMvc.perform(delete("/api/v1/auth/sessions").header(HttpHeaders.AUTHORIZATION, phone.bearer())
                        .cookie(phone.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loggedOut").value(2));
        refresh(mac).andExpect(status().isUnauthorized());
        refresh(other).andExpect(status().isUnauthorized());
        Login fresh = new Login(phone.access(), refreshCookie(refresh(phone).andExpect(status().isOk()).andReturn()));

        mockMvc.perform(delete("/api/v1/auth/sessions?others=false").header(HttpHeaders.AUTHORIZATION, fresh.bearer())
                        .cookie(fresh.cookie()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));
        refresh(fresh).andExpect(status().isUnauthorized());
    }

    @Test
    void 대표_관리자인_팀이_있으면_탈퇴할_수_없고_넘긴_뒤에는_탈퇴하고_다시_가입할_수_있다() throws Exception {
        Login mac = login(MAC_CHROME);
        long teamId = jdbcTemplate.queryForObject(
                "INSERT INTO teams (name, created_at) VALUES ('sec-팀', now()) RETURNING team_id", Long.class);
        long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, fields, status, created_at)
                VALUES (?, ?, true, true, '{}', 'ACTIVE', now()) RETURNING team_member_id
                """, Long.class, teamId, user.getId());

        mockMvc.perform(delete("/api/v1/me").header(HttpHeaders.AUTHORIZATION, mac.bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USER_409_OWNER_TRANSFER_REQUIRED"))
                .andExpect(jsonPath("$.message", containsString("sec-팀")));

        jdbcTemplate.update("UPDATE team_members SET is_owner = false WHERE team_member_id = ?", memberId);
        mockMvc.perform(delete("/api/v1/me").header(HttpHeaders.AUTHORIZATION, mac.bearer()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM team_members WHERE team_member_id = ?", String.class,
                memberId)).isEqualTo("REMOVED");
        assertThat(jdbcTemplate.queryForObject("SELECT name FROM users WHERE user_id = ?", String.class, user.getId()))
                .isEqualTo("탈퇴한 사용자");
        refresh(mac).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"" + EMAIL + "\", \"password\": \"" + PASSWORD + "\"}"))
                .andExpect(status().is4xxClientError());
        // 같은 이메일로 다시 가입할 수 있음
        mockMvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"다시\", \"email\": \"" + EMAIL + "\", \"password\": \"" + PASSWORD + "\"}"))
                .andExpect(status().is2xxSuccessful());
    }

    @Test
    void 비밀번호를_바꾸면_새_비밀번호로_로그인되고_지금_기기만_남는다() throws Exception {
        Login mac = login(MAC_CHROME);
        Login phone = login(IPHONE_SAFARI);

        changePassword(phone, PASSWORD, "changed5678")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loggedOut").value(1));

        refresh(mac).andExpect(status().isUnauthorized());
        refresh(phone).andExpect(status().isOk());
        assertThat(passwordEncoder.matches("changed5678",
                userRepository.findById(user.getId()).orElseThrow().getPasswordHash())).isTrue();
        loginWith("changed5678").andExpect(status().isOk());
        loginWith(PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void 지금_비밀번호가_틀리면_400이고_5번이면_잠긴다() throws Exception {
        Login mac = login(MAC_CHROME);

        changePassword(mac, "wrong1234", "changed5678")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_400_CURRENT_PASSWORD_WRONG"));
        for (int i = 0; i < 4; i++) {
            changePassword(mac, "wrong1234", "changed5678");
        }

        changePassword(mac, PASSWORD, "changed5678")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AUTH_429_LOGIN_LOCKED"));
        assertThat(passwordEncoder.matches(PASSWORD,
                userRepository.findById(user.getId()).orElseThrow().getPasswordHash())).isTrue();
    }

    @Test
    void 새_비밀번호가_규칙에_맞지_않거나_지금과_같으면_400() throws Exception {
        Login mac = login(MAC_CHROME);

        changePassword(mac, PASSWORD, "short1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
        changePassword(mac, PASSWORD, PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
    }

    @Test
    void Google로만_가입한_계정은_비밀번호를_바꿀_수_없다() throws Exception {
        Login mac = login(MAC_CHROME);
        jdbcTemplate.update("UPDATE users SET password_hash = NULL WHERE user_id = ?", user.getId());

        changePassword(mac, PASSWORD, "changed5678")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
    }

    @Test
    void 로그인하지_않으면_비밀번호를_바꿀_수_없다() throws Exception {
        mockMvc.perform(patch("/api/v1/auth/password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\": \"" + PASSWORD + "\", \"newPassword\": \"changed5678\"}"))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions changePassword(Login login, String current, String next) throws Exception {
        return mockMvc.perform(patch("/api/v1/auth/password").header(HttpHeaders.AUTHORIZATION, login.bearer())
                .cookie(login.cookie())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\": \"" + current + "\", \"newPassword\": \"" + next + "\"}"));
    }

    private ResultActions loginWith(String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + EMAIL + "\", \"password\": \"" + password + "\"}"));
    }

    private record Login(String access, String refresh) {

        String bearer() {
            return "Bearer " + access;
        }

        Cookie cookie() {
            return new Cookie(RefreshTokenCookie.NAME, refresh);
        }
    }

    private Login login(String userAgent) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login").header(HttpHeaders.USER_AGENT, userAgent)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"" + EMAIL + "\", \"password\": \"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String access = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("data").get("accessToken").asString();
        return new Login(access, refreshCookie(result));
    }

    private ResultActions sessions(Login login) throws Exception {
        return mockMvc.perform(get("/api/v1/auth/sessions").header(HttpHeaders.AUTHORIZATION, login.bearer())
                .cookie(login.cookie()));
    }

    private ResultActions refresh(Login login) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh").cookie(login.cookie()));
    }

    private String currentSession(Login login) {
        try {
            return objectMapper.readTree(sessions(login).andReturn().getResponse().getContentAsString())
                    .get("data").valueStream()
                    .filter(node -> node.get("current").asBoolean())
                    .findFirst().orElseThrow().get("sessionId").asString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String refreshCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(RefreshTokenCookie.NAME);
        assertThat(cookie).isNotNull();
        return cookie.getValue();
    }
}
