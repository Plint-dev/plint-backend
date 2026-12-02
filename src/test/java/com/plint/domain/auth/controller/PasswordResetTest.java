package com.plint.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.RefreshTokenCookie;
import com.plint.infra.mail.MailService;

@SpringBootTest
@AutoConfigureMockMvc
class PasswordResetTest {

    private static final String EMAIL = "jiwoo@test.plint";
    private static final String PASSWORD = "plint1234";
    private static final String NEW_PASSWORD = "newpass5678";
    private static final Pattern CODE_PATTERN = Pattern.compile("\\d{6}");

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

    @MockitoBean
    private MailService mailService;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@test.plint'");
        Set<String> keys = redisTemplate.keys("auth:*");
        if (!keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Test
    void 코드를_받아_새_비밀번호로_바꾸면_새_비밀번호로_로그인된다() throws Exception {
        verifiedUser();

        sendCode("JiWoo@Test.plint")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresInSec").value(600));
        reset(EMAIL, sentCode(), NEW_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("COMMON_200_OK"));

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(passwordEncoder.matches(NEW_PASSWORD, user.getPasswordHash())).isTrue();
        login(EMAIL, PASSWORD).andExpect(status().isUnauthorized());
        login(EMAIL, NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void 재설정하면_모든_기기가_로그아웃된다() throws Exception {
        verifiedUser();
        Cookie refresh = login(EMAIL, PASSWORD).andReturn().getResponse().getCookie(RefreshTokenCookie.NAME);

        sendCode(EMAIL);
        reset(EMAIL, sentCode(), NEW_PASSWORD).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/auth/refresh").cookie(refresh))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_401_REFRESH_EXPIRED"));
    }

    @Test
    void 로그인_잠금도_풀린다() throws Exception {
        verifiedUser();
        for (int i = 0; i < 5; i++) {
            login(EMAIL, "wrong1234");
        }
        login(EMAIL, PASSWORD).andExpect(jsonPath("$.code").value("AUTH_429_LOGIN_LOCKED"));

        sendCode(EMAIL);
        reset(EMAIL, sentCode(), NEW_PASSWORD).andExpect(status().isOk());

        login(EMAIL, NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void 없는_이메일도_같은_응답이고_메일은_보내지_않는다() throws Exception {
        sendCode("nobody@test.plint")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresInSec").value(600));

        verify(mailService, never()).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void 메일_인증_전_계정에는_보내지_않는다() throws Exception {
        userRepository.save(User.createWithEmail(EMAIL, passwordEncoder.encode(PASSWORD), "이지우"));

        sendCode(EMAIL).andExpect(status().isOk());

        verify(mailService, never()).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void Google로만_가입한_계정에는_코드_대신_Google_로그인_안내를_보낸다() throws Exception {
        userRepository.save(User.createWithGoogle(EMAIL, "이지우", "google-sub-9", LocalDateTime.now()));

        sendCode(EMAIL).andExpect(status().isOk());

        verify(mailService).send(eq(EMAIL), eq("[Plint] 비밀번호 재설정 안내"), contains("Google"), anyString());
        assertThat(redisTemplate.hasKey("auth:reset-password-code:" + EMAIL)).isFalse();
    }

    @Test
    void Google_안내_메일이_실패해도_같은_응답() throws Exception {
        userRepository.save(User.createWithGoogle(EMAIL, "이지우", "google-sub-9", LocalDateTime.now()));
        doThrow(new MailSendException("down")).when(mailService).send(anyString(), anyString(), anyString(), anyString());

        sendCode(EMAIL).andExpect(status().isOk());
    }

    @Test
    void 일분_안에_다시_요청하면_없는_이메일도_429() throws Exception {
        sendCode("nobody@test.plint");

        sendCode("nobody@test.plint")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AUTH_429_TOO_MANY_REQUESTS"));
    }

    @Test
    void 틀린_코드면_400이고_비밀번호는_그대로() throws Exception {
        verifiedUser();
        sendCode(EMAIL);
        String wrong = sentCode().equals("000000") ? "111111" : "000000";

        reset(EMAIL, wrong, NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_400_CODE_INVALID"));

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(passwordEncoder.matches(PASSWORD, user.getPasswordHash())).isTrue();
    }

    @Test
    void 코드는_한_번만_쓸_수_있다() throws Exception {
        verifiedUser();
        sendCode(EMAIL);
        String code = sentCode();
        reset(EMAIL, code, NEW_PASSWORD).andExpect(status().isOk());

        reset(EMAIL, code, "another9999")
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("AUTH_410_CODE_EXPIRED"));
    }

    @Test
    void 새_비밀번호가_규칙에_맞지_않으면_400() throws Exception {
        verifiedUser();
        sendCode(EMAIL);

        reset(EMAIL, sentCode(), "onlyletters")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
    }

    @Test
    void 가입용_코드로는_재설정할_수_없다() throws Exception {
        verifiedUser();
        redisTemplate.opsForHash().put("auth:email-code:" + EMAIL, "code", "123456");
        redisTemplate.opsForHash().put("auth:email-code:" + EMAIL, "failed", "0");

        reset(EMAIL, "123456", NEW_PASSWORD)
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("AUTH_410_CODE_EXPIRED"));
    }

    @Test
    void 인증_코드_API로는_재설정_코드를_받을_수_없다() throws Exception {
        verifiedUser();

        mockMvc.perform(post("/api/v1/auth/email/code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "purpose": "RESET_PASSWORD"}
                                """.formatted(EMAIL)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
        verify(mailService, never()).send(anyString(), anyString(), anyString(), anyString());
    }

    private User verifiedUser() {
        User user = User.createWithEmail(EMAIL, passwordEncoder.encode(PASSWORD), "이지우");
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private ResultActions sendCode(String email) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/password/reset/code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s"}
                        """.formatted(email)));
    }

    private ResultActions reset(String email, String code, String newPassword) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/password/reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "code": "%s", "newPassword": "%s"}
                        """.formatted(email, code, newPassword)));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(email, password)));
    }

    // 마지막으로 보낸 재설정 메일에서 6자리 코드를 꺼냄
    private String sentCode() {
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(mailService, atLeastOnce()).send(eq(EMAIL), subject.capture(), text.capture(), html.capture());
        Matcher matcher = CODE_PATTERN.matcher(text.getValue());
        assertThat(matcher.find()).isTrue();
        String code = matcher.group();
        assertThat(subject.getValue()).isEqualTo("[Plint] 비밀번호 재설정 코드 " + code);
        assertThat(html.getValue()).contains(code).contains("비밀번호 재설정 코드예요");
        return code;
    }
}
