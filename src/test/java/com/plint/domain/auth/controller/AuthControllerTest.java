package com.plint.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.infra.mail.MailService;

@SpringBootTest
@AutoConfigureMockMvc
class AuthControllerTest {

    private static final String EMAIL = "seoyun@test.plint";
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
    void 가입하면_201과_메일_인증_단계를_준다() throws Exception {
        signup("Seoyun@Test.plint", "plint1234")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("COMMON_200_OK"))
                .andExpect(jsonPath("$.data.userId").isNumber())
                .andExpect(jsonPath("$.data.emailVerified").value(false))
                .andExpect(jsonPath("$.data.next").value("VERIFY_EMAIL"));

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(user.getName()).isEqualTo("한서윤");
        assertThat(passwordEncoder.matches("plint1234", user.getPasswordHash())).isTrue();
        assertThat(user.isEmailVerified()).isFalse();
    }

    @Test
    void 인증을_마친_이메일로_다시_가입하면_409() throws Exception {
        signup(EMAIL, "plint1234");
        sendCode(EMAIL, "SIGNUP");
        verifyCode(EMAIL, sentCode());

        signup("SEOYUN@test.plint", "plint1234")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AUTH_409_EMAIL_ALREADY_USED"));
    }

    @Test
    void 인증_전_계정에_다시_가입하면_비밀번호를_덮어쓴다() throws Exception {
        signup(EMAIL, "attacker1234");

        signup("SEOYUN@test.plint", "plint5678")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.next").value("VERIFY_EMAIL"));

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(passwordEncoder.matches("plint5678", user.getPasswordHash())).isTrue();
    }

    @Test
    void 남이_먼저_가입해_둔_비밀번호와_다르면_인증할_수_없다() throws Exception {
        signup(EMAIL, "attacker1234");
        sendCode(EMAIL, "SIGNUP");

        verifyCode(EMAIL, sentCode(), "plint5678")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_400_PASSWORD_MISMATCH"));
        assertThat(userRepository.findByEmail(EMAIL).orElseThrow().isEmailVerified()).isFalse();
    }

    @Test
    void 비밀번호가_달라도_코드는_남아_다시_가입한_뒤_그대로_쓸_수_있다() throws Exception {
        signup(EMAIL, "attacker1234");
        sendCode(EMAIL, "SIGNUP");
        String code = sentCode();
        verifyCode(EMAIL, code, "plint5678")
                .andExpect(jsonPath("$.code").value("AUTH_400_PASSWORD_MISMATCH"));

        signup(EMAIL, "plint5678");

        verifyCode(EMAIL, code, "plint5678")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString());
    }

    @Test
    void 비밀번호가_72바이트를_넘으면_400() throws Exception {
        signup(EMAIL, "가".repeat(25) + "a1") // 27자지만 77바이트
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_400_PASSWORD_TOO_LONG"));
    }

    @Test
    void 비밀번호에_숫자가_없으면_400() throws Exception {
        signup(EMAIL, "plintplint")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
    }

    @Test
    void 비밀번호에_공백이_있으면_400() throws Exception {
        signup(EMAIL, "plint 1234")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
    }

    @Test
    void 인증_코드를_메일로_보낸다() throws Exception {
        signup(EMAIL, "plint1234");

        sendCode(EMAIL, "SIGNUP")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresInSec").value(600));

        assertThat(sentCode()).hasSize(6);
    }

    @Test
    void 가입하지_않은_이메일은_404() throws Exception {
        sendCode(EMAIL, "SIGNUP")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AUTH_404_USER_NOT_FOUND"));
    }

    @Test
    void 일분_안에_다시_요청하면_429() throws Exception {
        signup(EMAIL, "plint1234");
        sendCode(EMAIL, "SIGNUP");

        sendCode(EMAIL, "SIGNUP")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AUTH_429_TOO_MANY_REQUESTS"));
    }

    @Test
    void 비밀번호가_있는_계정은_비밀번호_추가_코드를_받을_수_없다() throws Exception {
        signup(EMAIL, "plint1234");

        sendCode(EMAIL, "ADD_PASSWORD")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AUTH_409_PASSWORD_ALREADY_SET"));
        verify(mailService, never()).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void Google_계정에_비밀번호를_추가하면_이메일로도_로그인할_수_있다() throws Exception {
        saveGoogleUser();
        sendCode(EMAIL, "ADD_PASSWORD").andExpect(status().isOk());

        verifyCode(EMAIL, sentCode(), "newpass12", "ADD_PASSWORD")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refreshToken=")));

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(passwordEncoder.matches("newpass12", user.getPasswordHash())).isTrue();
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "newpass12"}
                                """.formatted(EMAIL)))
                .andExpect(status().isOk());
    }

    @Test
    void 비밀번호_추가_코드로는_가입_인증을_할_수_없다() throws Exception {
        saveGoogleUser();
        sendCode(EMAIL, "ADD_PASSWORD");

        verifyCode(EMAIL, sentCode(), "newpass12", "SIGNUP")
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("AUTH_410_CODE_EXPIRED"));
    }

    @Test
    void 추가할_비밀번호가_규칙에_맞지_않으면_400() throws Exception {
        saveGoogleUser();
        sendCode(EMAIL, "ADD_PASSWORD");

        verifyCode(EMAIL, sentCode(), "onlyletters", "ADD_PASSWORD")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
        assertThat(userRepository.findByEmail(EMAIL).orElseThrow().hasPassword()).isFalse();
    }

    @Test
    void 메일_발송에_실패하면_503이고_바로_다시_요청할_수_있다() throws Exception {
        signup(EMAIL, "plint1234");
        doThrow(new MailSendException("smtp down")).when(mailService).send(eq(EMAIL), anyString(), anyString(), anyString());

        sendCode(EMAIL, "SIGNUP")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTH_503_MAIL_SEND_FAILED"));
        sendCode(EMAIL, "SIGNUP")
                .andExpect(status().isServiceUnavailable()); // 429가 아니라 다시 발송 시도
    }

    @Test
    void 코드가_맞으면_인증을_마치고_토큰을_준다() throws Exception {
        signup(EMAIL, "plint1234");
        sendCode(EMAIL, "SIGNUP");
        String code = sentCode();

        verifyCode(EMAIL, code)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.user.email").value(EMAIL))
                .andExpect(jsonPath("$.data.user.name").value("한서윤"))
                .andExpect(jsonPath("$.data.next").value("ONBOARDING"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, allOf(
                        containsString("refreshToken="), containsString("HttpOnly"),
                        containsString("Path=/api/v1/auth"), containsString("Max-Age=1209600"))));

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(redisTemplate.keys("auth:refresh:" + user.getId() + ":*")).hasSize(1);

        // 한 번 쓴 코드는 다시 쓸 수 없음
        verifyCode(EMAIL, code)
                .andExpect(status().isGone());
    }

    @Test
    void 인증을_마친_이메일은_코드를_다시_받을_수_없다() throws Exception {
        signup(EMAIL, "plint1234");
        sendCode(EMAIL, "SIGNUP");
        verifyCode(EMAIL, sentCode());
        redisTemplate.delete("auth:email-cooldown:" + EMAIL);

        sendCode(EMAIL, "SIGNUP")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AUTH_409_EMAIL_ALREADY_VERIFIED"));
    }

    @Test
    void 코드가_틀리면_400이고_다섯_번_틀리면_코드가_사라진다() throws Exception {
        signup(EMAIL, "plint1234");
        sendCode(EMAIL, "SIGNUP");
        String wrongCode = sentCode().equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 5; i++) {
            verifyCode(EMAIL, wrongCode)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AUTH_400_CODE_INVALID"));
        }

        verifyCode(EMAIL, sentCode())
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("AUTH_410_CODE_EXPIRED"));
    }

    @Test
    void 코드를_받지_않았으면_410() throws Exception {
        signup(EMAIL, "plint1234");

        verifyCode(EMAIL, "123456")
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("AUTH_410_CODE_EXPIRED"));
    }

    private ResultActions signup(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "한서윤", "email": "%s", "password": "%s"}
                        """.formatted(email, password)));
    }

    private ResultActions sendCode(String email, String purpose) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/email/code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "purpose": "%s"}
                        """.formatted(email, purpose)));
    }

    private ResultActions verifyCode(String email, String code) throws Exception {
        return verifyCode(email, code, "plint1234");
    }

    private ResultActions verifyCode(String email, String code, String password) throws Exception {
        return verifyCode(email, code, password, "SIGNUP");
    }

    private ResultActions verifyCode(String email, String code, String password, String purpose) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/email/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "code": "%s", "password": "%s", "purpose": "%s"}
                        """.formatted(email, code, password, purpose)));
    }

    // 비밀번호 없이 Google로만 가입한 계정
    private void saveGoogleUser() {
        userRepository.save(User.createWithGoogle(EMAIL, "한서윤", "google-sub-1", LocalDateTime.now()));
    }

    // 마지막으로 보낸 메일 본문에서 6자리 코드를 꺼냄
    private String sentCode() {
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(mailService, atLeastOnce()).send(eq(EMAIL), subject.capture(), text.capture(), html.capture());
        Matcher matcher = CODE_PATTERN.matcher(text.getValue());
        assertThat(matcher.find()).isTrue();
        String code = matcher.group();
        // 제목 · HTML 본문에도 같은 코드가 들어감
        assertThat(subject.getValue()).isEqualTo("[Plint] 인증 코드 " + code);
        assertThat(html.getValue()).contains(code).contains("10분");
        return code;
    }
}
