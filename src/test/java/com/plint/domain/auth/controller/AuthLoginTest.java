package com.plint.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.security.jwt.RefreshTokenCookie;
import com.plint.global.security.jwt.TestTokens;

@SpringBootTest
@AutoConfigureMockMvc
class AuthLoginTest {

    private static final String EMAIL = "minji@test.plint";
    private static final String PASSWORD = "plint1234";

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
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (SELECT user_id FROM users WHERE email LIKE '%@test.plint')");
        jdbcTemplate.update("DELETE FROM team_members WHERE user_id IN (SELECT user_id FROM users WHERE email LIKE '%@test.plint')");
        jdbcTemplate.update("DELETE FROM projects WHERE team_id IN (SELECT team_id FROM teams WHERE name LIKE 'test-%')");
        jdbcTemplate.update("DELETE FROM teams WHERE name LIKE 'test-%'");
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@test.plint'");
        Set<String> keys = redisTemplate.keys("auth:*");
        if (!keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Test
    void 로그인하면_토큰과_Refresh_쿠키를_준다() throws Exception {
        User user = verifiedUser();

        login(EMAIL, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.user.id").value(user.getId()))
                .andExpect(jsonPath("$.data.next").value("ONBOARDING"))
                .andExpect(jsonPath("$.data.teamId").doesNotExist())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, allOf(
                        containsString("refreshToken="), containsString("HttpOnly"), containsString("Path=/api/v1/auth"))));
    }

    @Test
    void 이메일_대소문자는_구분하지_않는다() throws Exception {
        verifiedUser();

        login("MINJI@Test.plint", PASSWORD).andExpect(status().isOk());
    }

    @Test
    void 소속_팀이_있으면_홈과_최근_프로젝트로_보낸다() throws Exception {
        User user = verifiedUser();
        long teamId = createTeam("test-grocery");
        addMember(teamId, user.getId(), "ACTIVE");
        createProject(teamId, "첫 프로젝트", LocalDateTime.now().minusDays(1));
        long latest = createProject(teamId, "새 프로젝트", LocalDateTime.now());

        login(EMAIL, PASSWORD)
                .andExpect(jsonPath("$.data.next").value("HOME"))
                .andExpect(jsonPath("$.data.teamId").value(teamId))
                .andExpect(jsonPath("$.data.projectId").value(latest));
    }

    @Test
    void 승인_대기_중이면_승인_대기_화면으로_보낸다() throws Exception {
        User user = verifiedUser();
        long teamId = createTeam("test-pending");
        addMember(teamId, user.getId(), "PENDING_APPROVAL");

        login(EMAIL, PASSWORD)
                .andExpect(jsonPath("$.data.next").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.data.teamId").value(teamId))
                .andExpect(jsonPath("$.data.projectId").doesNotExist());
    }

    @Test
    void 비밀번호가_틀리거나_없는_이메일이면_같은_401() throws Exception {
        verifiedUser();

        login(EMAIL, "wrong1234")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_401_LOGIN_FAILED"));
        login("nobody@test.plint", PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_401_LOGIN_FAILED"));
    }

    @Test
    void 메일_인증_전이면_비밀번호가_맞을_때만_403() throws Exception {
        userRepository.save(User.createWithEmail(EMAIL, passwordEncoder.encode(PASSWORD), "김민지"));

        login(EMAIL, "wrong1234")
                .andExpect(jsonPath("$.code").value("AUTH_401_LOGIN_FAILED"));
        login(EMAIL, PASSWORD)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_403_EMAIL_NOT_VERIFIED"));
    }

    @Test
    void 다섯_번_틀리면_비밀번호가_맞아도_잠긴다() throws Exception {
        verifiedUser();
        for (int i = 0; i < 5; i++) {
            login(EMAIL, "wrong1234").andExpect(status().isUnauthorized());
        }

        login(EMAIL, PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AUTH_429_LOGIN_LOCKED"));
    }

    @Test
    void 로그인에_성공하면_틀린_횟수가_초기화된다() throws Exception {
        verifiedUser();
        for (int i = 0; i < 4; i++) {
            login(EMAIL, "wrong1234");
        }
        login(EMAIL, PASSWORD).andExpect(status().isOk());

        for (int i = 0; i < 4; i++) {
            login(EMAIL, "wrong1234");
        }
        login(EMAIL, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void 재발급하면_Refresh_Token도_새로_바뀐다() throws Exception {
        verifiedUser();
        String oldRefresh = refreshCookie(login(EMAIL, PASSWORD).andReturn());

        MvcResult result = refresh(oldRefresh)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andReturn();

        assertThat(refreshCookie(result)).isNotBlank().isNotEqualTo(oldRefresh);
    }

    @Test
    void 동시에_같은_토큰으로_재발급해도_로그인이_풀리지_않는다() throws Exception {
        verifiedUser();
        String oldRefresh = refreshCookie(login(EMAIL, PASSWORD).andReturn());

        // 탭 두 개가 같은 쿠키로 동시에 재발급
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return refresh(oldRefresh).andReturn();
                }));
            }
            start.countDown();

            List<String> issued = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                MvcResult result = future.get(10, TimeUnit.SECONDS);
                assertThat(result.getResponse().getStatus()).isEqualTo(200);
                issued.add(refreshCookie(result));
            }
            assertThat(issued.get(0)).isEqualTo(issued.get(1)).isNotEqualTo(oldRefresh);

            refresh(issued.get(0)).andExpect(status().isOk());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void 다시_로그인하면_옛_세션_토큰은_유예를_받지_못한다() throws Exception {
        verifiedUser();
        String oldRefresh = refreshCookie(login(EMAIL, PASSWORD).andReturn());
        refresh(oldRefresh).andExpect(status().isOk()); // oldRefresh가 직전 토큰으로 10초 기록됨
        login(EMAIL, PASSWORD).andExpect(status().isOk()); // 새 세션

        refresh(oldRefresh)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_401_REFRESH_EXPIRED"));
    }

    @Test
    void 유예_시간이_지난_뒤_이미_쓴_토큰이_오면_모두_끊는다() throws Exception {
        User user = verifiedUser();
        String oldRefresh = refreshCookie(login(EMAIL, PASSWORD).andReturn());
        String newRefresh = refreshCookie(refresh(oldRefresh).andReturn());
        redisTemplate.delete("auth:refresh-prev:" + user.getId()); // 10초 유예가 지난 상태

        refresh(oldRefresh)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_401_REFRESH_EXPIRED"));
        // 탈취 의심 → 정상 사용자가 가진 새 토큰도 무효, 다시 로그인
        refresh(newRefresh)
                .andExpect(jsonPath("$.code").value("AUTH_401_REFRESH_EXPIRED"));
    }

    @Test
    void 쿠키가_없거나_위조됐으면_재발급할_수_없다() throws Exception {
        mockMvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_401_REFRESH_EXPIRED"));
        refresh("not-a-jwt")
                .andExpect(jsonPath("$.code").value("AUTH_401_REFRESH_EXPIRED"));
    }

    @Test
    void Access_Token으로는_재발급할_수_없다() throws Exception {
        User user = verifiedUser();

        refresh(jwtTokenProvider.createAccessToken(user.getId()))
                .andExpect(jsonPath("$.code").value("AUTH_401_REFRESH_EXPIRED"));
    }

    @Test
    void 로그아웃하면_쿠키를_지우고_재발급할_수_없다() throws Exception {
        verifiedUser();
        MvcResult loginResult = login(EMAIL, PASSWORD).andReturn();
        String accessToken = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .get("data").get("accessToken").asString();
        String refreshToken = refreshCookie(loginResult);

        mockMvc.perform(post("/api/v1/auth/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        refresh(refreshToken)
                .andExpect(jsonPath("$.code").value("AUTH_401_REFRESH_EXPIRED"));
    }

    @Test
    void 로그아웃은_토큰이_있어야_한다() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("COMMON_401_UNAUTHORIZED"));
    }

    @Test
    void 내_정보에_소속_팀과_안_읽은_알림_수가_나온다() throws Exception {
        User user = verifiedUser();
        long teamId = createTeam("test-grocery");
        long memberId = addMember(teamId, user.getId(), "ACTIVE");
        jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, 'PLANNER'), (?, 'QA')",
                memberId, memberId);
        jdbcTemplate.update("INSERT INTO notifications (user_id, team_id, type, created_at) VALUES (?, ?, 'NEW_ISSUE', now())",
                user.getId(), teamId);

        me(jwtTokenProvider.createAccessToken(user.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(EMAIL))
                .andExpect(jsonPath("$.data.loginMethods[0]").value("PASSWORD"))
                .andExpect(jsonPath("$.data.teams[0].teamId").value(teamId))
                .andExpect(jsonPath("$.data.teams[0].teamName").value("test-grocery"))
                .andExpect(jsonPath("$.data.teams[0].isAdmin").value(true))
                .andExpect(jsonPath("$.data.teams[0].jobs[0]").value("PLANNER"))
                .andExpect(jsonPath("$.data.teams[0].jobs[1]").value("QA"))
                .andExpect(jsonPath("$.data.teams[0].fields[0]").value("POLICY"))
                .andExpect(jsonPath("$.data.teams[0].menus").value(contains(
                        "HOME", "DOCUMENT", "REQUIREMENT", "ISSUE", "SCHEDULE", "FEEDBACK", "TEAM_RULE", "MEMBER")))
                .andExpect(jsonPath("$.data.unreadNotifications").value(1));
    }

    @Test
    void 토큰이_없으면_401() throws Exception {
        mockMvc.perform(get("/api/v1/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("COMMON_401_UNAUTHORIZED"));
    }

    @Test
    void 만료된_토큰이면_재발급하라는_401() throws Exception {
        User user = verifiedUser();
        me(TestTokens.expiredAccessToken(jwtTokenProvider.getSecretKey(), user.getId()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_401_TOKEN_EXPIRED"));
    }

    @Test
    void Refresh_Token을_Access_Token_자리에_쓸_수_없다() throws Exception {
        User user = verifiedUser();

        me(jwtTokenProvider.createRefreshToken(user.getId()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("COMMON_401_UNAUTHORIZED"));
    }

    private User verifiedUser() {
        User user = User.createWithEmail(EMAIL, passwordEncoder.encode(PASSWORD), "김민지");
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private long createTeam(String name) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO teams (name, created_at) VALUES (?, now()) RETURNING team_id", Long.class, name);
    }

    private long addMember(long teamId, long userId, String status) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, fields, status, created_at)
                VALUES (?, ?, true, true, ARRAY['POLICY', 'UX'], ?, now()) RETURNING team_member_id
                """, Long.class, teamId, userId, status);
    }

    private long createProject(long teamId, String name, LocalDateTime createdAt) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, ?, ?) RETURNING project_id",
                Long.class, teamId, name, createdAt);
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(email, password)));
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie(RefreshTokenCookie.NAME, refreshToken)));
    }

    private ResultActions me(String accessToken) throws Exception {
        return mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
    }

    private String refreshCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(RefreshTokenCookie.NAME);
        assertThat(cookie).isNotNull();
        return cookie.getValue();
    }
}
