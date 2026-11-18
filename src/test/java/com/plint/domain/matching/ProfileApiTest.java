package com.plint.domain.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.oauth.GithubOAuthClient;
import com.plint.infra.oauth.GithubOAuthClient.GithubUser;

/**
 * 팀 찾기 프로필 · GitHub 연결 (MAT-07 ~ 10)
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProfileApiTest {

    private static final String DOMAIN = "@profile.test.plint";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Value("${frontend.url}")
    private String frontendUrl;

    // 실제 GitHub은 부르지 않음
    @MockitoBean
    private GithubOAuthClient githubOAuthClient;

    private User user;

    @BeforeEach
    void setUp() {
        cleanUp();
        user = User.createWithEmail("doyun" + DOMAIN, "hash", "임도윤");
        user.verifyEmail(LocalDateTime.now());
        user = userRepository.save(user);
        when(githubOAuthClient.configured()).thenReturn(true);
        when(githubOAuthClient.authorizeUrl(anyString())).thenAnswer(invocation ->
                "https://github.com/login/oauth/authorize?state=" + invocation.getArgument(0));
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 프로필을_저장하면_조회된다() throws Exception {
        profile(user).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exists").value(false))
                .andExpect(jsonPath("$.data.name").value("임도윤"))
                .andExpect(jsonPath("$.data.roles").isEmpty());

        save(user, """
                {"roles": ["QA", "QA"], "skills": [" 테스트 설계 ", "Postman", ""], "availableHours": "주 12시간 · 평일 저녁",
                 "workType": "ONLINE", "portfolioUrl": "https://notion.so/doyun-qa", "githubUrl": "https://github.com/doyun"}
                """).andExpect(status().isOk());

        profile(user).andExpect(jsonPath("$.data.exists").value(true))
                .andExpect(jsonPath("$.data.email").value("doyun" + DOMAIN))
                .andExpect(jsonPath("$.data.roles", contains("QA")))
                .andExpect(jsonPath("$.data.skills", contains("테스트 설계", "Postman")))
                .andExpect(jsonPath("$.data.availableHours").value("주 12시간 · 평일 저녁"))
                .andExpect(jsonPath("$.data.githubUrl").value("https://github.com/doyun"))
                .andExpect(jsonPath("$.data.githubConnected").value(false));
    }

    @Test
    void 프로필_입력_검사() throws Exception {
        save(user, "{\"roles\": []}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("역할을 하나 이상 골라 주세요."));
        save(user, "{\"roles\": [\"CEO\"]}").andExpect(status().isBadRequest());
        save(user, "{\"roles\": [\"QA\"], \"workType\": \"SPACE\"}").andExpect(status().isBadRequest());
        save(user, "{\"roles\": [\"QA\"], \"portfolioUrl\": \"javascript:alert(1)\"}").andExpect(status().isBadRequest());
    }

    @Test
    void GitHub을_연결하면_아이디와_주소가_채워지고_state는_한_번만_쓴다() throws Exception {
        authorize(user).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MATCH_400_PROFILE_REQUIRED"));
        save(user, "{\"roles\": [\"QA\"], \"githubUrl\": \"https://github.com/someone-else\"}").andExpect(status().isOk());

        String authorizeUrl = com.jayway.jsonpath.JsonPath.read(authorize(user, "/find-team/apply/5")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.data.authorizeUrl");
        String state = UriComponentsBuilder.fromUriString(authorizeUrl).build().getQueryParams().getFirst("state");
        when(githubOAuthClient.fetchUser("code-1")).thenReturn(new GithubUser("doyun-lim", "https://github.com/doyun-lim"));

        mockMvc.perform(get("/api/v1/me/profile/github/callback").param("code", "code-1").param("state", state))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, frontendUrl + "/find-team/apply/5?github=connected"));
        profile(user).andExpect(jsonPath("$.data.githubConnected").value(true))
                .andExpect(jsonPath("$.data.githubLogin").value("doyun-lim"))
                .andExpect(jsonPath("$.data.githubUrl").value("https://github.com/doyun-lim"));

        // 같은 state는 다시 못 씀, 연결한 뒤 프로필을 저장해도 GitHub 주소는 그대로
        mockMvc.perform(get("/api/v1/me/profile/github/callback").param("code", "code-1").param("state", state))
                .andExpect(header().string(HttpHeaders.LOCATION,
                        frontendUrl + "/find-team/profile?error=AUTH_400_INVALID_STATE"));
        save(user, "{\"roles\": [\"QA\"], \"githubUrl\": \"https://github.com/other\"}").andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT github_url FROM users WHERE user_id = ?", String.class,
                user.getId())).isEqualTo("https://github.com/doyun-lim");
    }

    @Test
    void GitHub_인증이_실패하면_에러_코드로_돌려보낸다() throws Exception {
        save(user, "{\"roles\": [\"QA\"]}").andExpect(status().isOk());
        String authorizeUrl = com.jayway.jsonpath.JsonPath.read(authorize(user)
                .andReturn().getResponse().getContentAsString(), "$.data.authorizeUrl");
        String state = UriComponentsBuilder.fromUriString(authorizeUrl).build().getQueryParams().getFirst("state");
        when(githubOAuthClient.fetchUser("bad")).thenThrow(new BusinessException(ErrorCode.MATCH_401_GITHUB_FAILED));

        mockMvc.perform(get("/api/v1/me/profile/github/callback").param("code", "bad").param("state", state))
                .andExpect(header().string(HttpHeaders.LOCATION,
                        frontendUrl + "/find-team/profile?error=MATCH_401_GITHUB_FAILED"));
        profile(user).andExpect(jsonPath("$.data.githubConnected").value(false));
    }

    @Test
    void 지원용_프로필을_여러_개_만들고_기본을_바꾸면_MAT_07이_기본_프로필을_보여_준다() throws Exception {
        long first = createProfile("{\"title\": \"백엔드용\", \"roles\": [\"BACKEND\"], \"skills\": [\"Spring\"]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.isDefault").value(true))
                .andReturn().getResponse().getContentAsString().transform(ProfileApiTest::profileId);
        long second = createProfile("{\"title\": \"QA용\", \"roles\": [\"QA\"], \"workType\": \"ONLINE\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.isDefault").value(false))
                .andReturn().getResponse().getContentAsString().transform(ProfileApiTest::profileId);

        perform(get("/api/v1/me/profiles"))
                .andExpect(jsonPath("$.data[*].profileId", contains((int) first, (int) second)));
        profile(user).andExpect(jsonPath("$.data.roles[0]").value("BACKEND"));

        perform(put("/api/v1/me/profiles/" + second + "/default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isDefault").value(true));
        profile(user).andExpect(jsonPath("$.data.roles[0]").value("QA"));
        perform(get("/api/v1/me/profiles")).andExpect(jsonPath("$.data[0].profileId").value(second));

        perform(put("/api/v1/me/profiles/" + first).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\": \"서버용\", \"roles\": [\"BACKEND\"], \"skills\": [\"Kotlin\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("서버용"))
                .andExpect(jsonPath("$.data.skills[0]").value("Kotlin"));

        // 기본 프로필을 지우면 남은 것 중 최근에 고친 프로필이 기본
        perform(delete("/api/v1/me/profiles/" + second)).andExpect(status().isOk());
        perform(get("/api/v1/me/profiles"))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].profileId").value(first))
                .andExpect(jsonPath("$.data[0].isDefault").value(true));
    }

    @Test
    void 지원용_프로필은_5개까지_이름이_없거나_남의_프로필이면_막는다() throws Exception {
        for (int i = 1; i <= 5; i++) {
            createProfile("{\"title\": \"프로필" + i + "\", \"roles\": [\"QA\"]}").andExpect(status().isCreated());
        }
        createProfile("{\"title\": \"여섯\", \"roles\": [\"QA\"]}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_PROFILE_LIMIT"));
        createProfile("{\"title\": \" \", \"roles\": [\"QA\"]}").andExpect(status().isBadRequest());

        long mine = jdbcTemplate.queryForObject(
                "SELECT profile_id FROM applicant_profiles WHERE user_id = ? LIMIT 1", Long.class, user.getId());
        User other = userRepository.save(User.createWithEmail("other" + DOMAIN, "hash", "남"));
        mockMvc.perform(delete("/api/v1/me/profiles/" + mine).header(HttpHeaders.AUTHORIZATION, bearer(other)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MATCH_404_PROFILE_NOT_FOUND"));
    }

    private ResultActions createProfile(String body) throws Exception {
        return perform(post("/api/v1/me/profiles").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions perform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private static long profileId(String body) {
        return Long.parseLong(body.replaceAll(".*\"profileId\":(\\d+).*", "$1"));
    }

    private ResultActions profile(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/me/profile").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions save(User user, String body) throws Exception {
        return mockMvc.perform(put("/api/v1/me/profile").header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions authorize(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/me/profile/github/authorize").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions authorize(User user, String redirect) throws Exception {
        return mockMvc.perform(get("/api/v1/me/profile/github/authorize").param("redirect", redirect)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private String bearer(User user) {
        return "Bearer " + jwtTokenProvider.createAccessToken(user.getId());
    }
}
