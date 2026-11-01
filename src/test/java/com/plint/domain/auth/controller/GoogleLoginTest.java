package com.plint.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.security.jwt.OAuthStateCookie;
import com.plint.global.security.jwt.RefreshTokenCookie;
import com.plint.infra.oauth.GoogleOAuthClient;
import com.plint.infra.oauth.GoogleUser;

@SpringBootTest
@AutoConfigureMockMvc
class GoogleLoginTest {

    private static final String EMAIL = "jiwoo@test.plint";
    private static final String CODE = "google-code";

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

    // 로그인 주소는 실제로 만들고, Google과 통신하는 부분만 바꿔 끼움
    @MockitoSpyBean
    private GoogleOAuthClient googleOAuthClient;

    @Value("${frontend.url}")
    private String frontendUrl;

    // 마지막으로 받은 state 쿠키 (로그인을 시작한 브라우저)
    private Cookie stateCookie;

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
    void 로그인_주소에_state와_nonce를_담는다() throws Exception {
        String authorizeUrl = authorize(null);

        var params = UriComponentsBuilder.fromUriString(authorizeUrl).build().getQueryParams();
        assertThat(authorizeUrl).startsWith("https://accounts.google.com/o/oauth2/v2/auth");
        assertThat(params.getFirst("response_type")).isEqualTo("code");
        assertThat(params.getFirst("state")).isNotBlank();
        assertThat(params.getFirst("nonce")).isNotBlank();
        assertThat(redisTemplate.hasKey("auth:oauth-state:" + params.getFirst("state"))).isTrue();
        assertThat(stateCookie).isNotNull();
        assertThat(stateCookie.getValue()).isEqualTo(params.getFirst("state"));
        assertThat(stateCookie.isHttpOnly()).isTrue();
    }

    @Test
    void 로그인을_시작한_브라우저가_아니면_state가_맞아도_실패() throws Exception {
        // 공격자가 자기 계정으로 받은 콜백 주소를 피해자 브라우저(쿠키 없음)가 여는 경우
        String state = stateOf(authorize(null));
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "김지우"));

        callback(state, null)
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/login?error=AUTH_400_INVALID_STATE"))
                .andExpect(noRefreshCookie());
        callback(state, new Cookie(OAuthStateCookie.NAME, "other-state"))
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/login?error=AUTH_400_INVALID_STATE"));
        assertThat(userRepository.findByEmail(EMAIL)).isEmpty();
        verify(googleOAuthClient, never()).fetchUser(anyString(), anyString());
    }

    @Test
    void 콜백이_끝나면_state_쿠키를_지운다() throws Exception {
        String state = stateOf(authorize(null));
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "김지우"));

        MvcResult result = callback(state).andReturn();

        Cookie deleted = result.getResponse().getCookie(OAuthStateCookie.NAME);
        assertThat(deleted).isNotNull();
        assertThat(deleted.getMaxAge()).isZero();
    }

    @Test
    void 처음이면_가입하고_쿠키를_설정해_프론트엔드로_보낸다() throws Exception {
        String state = stateOf(authorize(null));
        googleReturns(new GoogleUser("sub-1", "Jiwoo@Test.plint", true, "김지우"));

        MvcResult result = callback(state)
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/?next=ONBOARDING"))
                .andReturn();

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(user.getName()).isEqualTo("김지우");
        assertThat(user.getGoogleSub()).isEqualTo("sub-1");
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.hasPassword()).isFalse();

        // 프론트엔드는 쿠키로 Access Token을 받음
        Cookie refreshCookie = result.getResponse().getCookie(RefreshTokenCookie.NAME);
        assertThat(refreshCookie).isNotNull();
        assertThat(refreshCookie.isHttpOnly()).isTrue();
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString());
    }

    @Test
    void 요청한_경로로_돌아간다() throws Exception {
        String state = stateOf(authorize("/teams/3"));
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "김지우"));

        callback(state)
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/teams/3?next=ONBOARDING"));
    }

    @Test
    void 다른_사이트_주소로는_보내지_않는다() throws Exception {
        String state = stateOf(authorize("//evil.example"));
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "김지우"));

        callback(state)
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/?next=ONBOARDING"));
    }

    @Test
    void 같은_이메일_계정이_있으면_Google_계정을_연결한다() throws Exception {
        User existing = userRepository.save(User.createWithEmail(EMAIL, passwordEncoder.encode("plint1234"), "김지우"));
        existing.verifyEmail(LocalDateTime.now());
        userRepository.save(existing);
        String state = stateOf(authorize(null));
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "Jiwoo Kim"));

        callback(state).andExpect(status().isFound());

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(user.getId()).isEqualTo(existing.getId());
        assertThat(user.getGoogleSub()).isEqualTo("sub-1");
        assertThat(user.getName()).isEqualTo("김지우");
        assertThat(passwordEncoder.matches("plint1234", user.getPasswordHash())).isTrue();
    }

    @Test
    void 메일_인증_전_계정을_연결하면_인증을_마치고_비밀번호는_지운다() throws Exception {
        userRepository.save(User.createWithEmail(EMAIL, passwordEncoder.encode("attacker1234"), "남"));
        String state = stateOf(authorize(null));
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "김지우"));

        callback(state).andExpect(status().isFound());

        User user = userRepository.findByEmail(EMAIL).orElseThrow();
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.hasPassword()).isFalse();
    }

    @Test
    void 두_번째부터는_Google_계정으로_찾는다() throws Exception {
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "김지우"));
        callback(stateOf(authorize(null)));
        Long userId = userRepository.findByEmail(EMAIL).orElseThrow().getId();

        // Google 쪽 이메일이 바뀌어도 같은 회원
        googleReturns(new GoogleUser("sub-1", "changed@test.plint", true, "김지우"));
        callback(stateOf(authorize(null))).andExpect(status().isFound());

        assertThat(userRepository.findByGoogleSub("sub-1").orElseThrow().getId()).isEqualTo(userId);
        assertThat(userRepository.findByEmail("changed@test.plint")).isEmpty();
    }

    @Test
    void 저장하지_않은_state면_로그인_화면으로_보낸다() throws Exception {
        callback("unknown-state", new Cookie(OAuthStateCookie.NAME, "unknown-state"))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/login?error=AUTH_400_INVALID_STATE"))
                .andExpect(noRefreshCookie());
        verify(googleOAuthClient, never()).fetchUser(anyString(), anyString());
    }

    @Test
    void 같은_state는_한_번만_쓸_수_있다() throws Exception {
        String state = stateOf(authorize(null));
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "김지우"));
        callback(state).andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/?next=ONBOARDING"));

        callback(state)
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/login?error=AUTH_400_INVALID_STATE"));
    }

    @Test
    void Google_로그인을_취소하면_실패로_보낸다() throws Exception {
        String state = stateOf(authorize(null));

        mockMvc.perform(get("/api/v1/auth/oauth2/google/callback")
                        .param("state", state)
                        .param("error", "access_denied")
                        .cookie(stateCookie))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/login?error=AUTH_401_OAUTH_FAILED"));
        verify(googleOAuthClient, never()).fetchUser(anyString(), anyString());
    }

    @Test
    void Google에서_토큰을_못_받으면_실패로_보낸다() throws Exception {
        String state = stateOf(authorize(null));
        doThrow(new BusinessException(ErrorCode.AUTH_401_OAUTH_FAILED))
                .when(googleOAuthClient).fetchUser(eq(CODE), anyString());

        callback(state)
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/login?error=AUTH_401_OAUTH_FAILED"))
                .andExpect(noRefreshCookie());
    }

    @Test
    void Google이_확인하지_않은_이메일은_가입시키지_않는다() throws Exception {
        String state = stateOf(authorize(null));
        googleReturns(new GoogleUser("sub-1", EMAIL, false, "김지우"));

        callback(state)
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/login?error=AUTH_401_OAUTH_FAILED"));
        assertThat(userRepository.findByEmail(EMAIL)).isEmpty();
    }

    @Test
    void 다른_Google_계정과_연결된_이메일이면_실패() throws Exception {
        userRepository.save(User.createWithGoogle(EMAIL, "김지우", "sub-other", LocalDateTime.now()));
        String state = stateOf(authorize(null));
        googleReturns(new GoogleUser("sub-1", EMAIL, true, "김지우"));

        callback(state)
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/login?error=AUTH_401_OAUTH_FAILED"));
        assertThat(userRepository.findByEmail(EMAIL).orElseThrow().getGoogleSub()).isEqualTo("sub-other");
    }

    private String authorize(String redirect) throws Exception {
        var request = get("/api/v1/auth/oauth2/google/authorize");
        if (redirect != null) {
            request.param("redirect", redirect);
        }
        MvcResult result = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("COMMON_200_OK"))
                .andReturn();
        stateCookie = result.getResponse().getCookie(OAuthStateCookie.NAME);
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("authorizeUrl").asString();
    }

    private String stateOf(String authorizeUrl) {
        return UriComponentsBuilder.fromUriString(authorizeUrl).build().getQueryParams().getFirst("state");
    }

    private void googleReturns(GoogleUser googleUser) {
        doReturn(googleUser).when(googleOAuthClient).fetchUser(eq(CODE), anyString());
    }

    private ResultActions callback(String state) throws Exception {
        return callback(state, stateCookie);
    }

    private ResultActions callback(String state, Cookie cookie) throws Exception {
        var request = get("/api/v1/auth/oauth2/google/callback")
                .param("code", CODE)
                .param("state", state);
        if (cookie != null) {
            request.cookie(cookie);
        }
        return mockMvc.perform(request);
    }

    private ResultMatcher noRefreshCookie() {
        return result -> assertThat(result.getResponse().getCookie(RefreshTokenCookie.NAME)).isNull();
    }
}
