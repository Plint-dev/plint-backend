package com.plint.domain.user;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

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

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 마이페이지 계정 (AUTH-13 ~ 16, #149)
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccountApiTest {

    private static final String DOMAIN = "@account.test.plint";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    private User user;

    @BeforeEach
    void setUp() {
        cleanUp();
        user = user("me", "한서윤");
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 이름을_바꾸면_내_정보에도_바뀐_이름이_보인다() throws Exception {
        perform(patch("/api/v1/me").contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"  한서윤2 \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("한서윤2"));
        perform(get("/api/v1/me")).andExpect(jsonPath("$.data.name").value("한서윤2"));
        perform(patch("/api/v1/me").contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"   \"}"))
                .andExpect(status().isBadRequest());
        perform(patch("/api/v1/me").contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"" + "가".repeat(51) + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 프로필_이미지를_올리면_링크가_생기고_지우면_사라진다() throws Exception {
        perform(get("/api/v1/me")).andExpect(jsonPath("$.data.profileImageUrl").doesNotExist());

        upload(new MockMultipartFile("file", "me.png", "image/png", PNG))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profileImageUrl", containsString("/api/v1/files")));
        perform(get("/api/v1/me")).andExpect(jsonPath("$.data.profileImageUrl", containsString("signature=")));

        // 확장자만 png인 PDF는 막음
        upload(new MockMultipartFile("file", "fake.png", "image/png", "%PDF-1.7".getBytes()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("USER_400_INVALID_IMAGE"));

        perform(delete("/api/v1/me/profile-image"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profileImageUrl").doesNotExist());
        perform(get("/api/v1/me")).andExpect(jsonPath("$.data.profileImageUrl").doesNotExist());
    }

    @Test
    void 홈_칸은_기본값이_있고_서로_다른_3개만_저장된다() throws Exception {
        perform(get("/api/v1/me/home-settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.widgets", contains("WEEK_ISSUES", "PROJECT_ISSUES", "MY_REQUESTS")))
                .andExpect(jsonPath("$.data.available.length()").value(6));

        saveWidgets("[\"MY_TASKS\", \"WEEK_ISSUES\", \"RECRUITING\"]")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.widgets", contains("MY_TASKS", "WEEK_ISSUES", "RECRUITING")));
        perform(get("/api/v1/me/home-settings"))
                .andExpect(jsonPath("$.data.widgets", contains("MY_TASKS", "WEEK_ISSUES", "RECRUITING")));

        saveWidgets("[\"MY_TASKS\", \"MY_TASKS\", \"RECRUITING\"]").andExpect(status().isBadRequest());
        saveWidgets("[\"MY_TASKS\", \"WEEK_ISSUES\"]").andExpect(status().isBadRequest());
        saveWidgets("[\"NOTICES\", \"WEEK_ISSUES\", \"MY_TASKS\"]").andExpect(status().isBadRequest());
    }

    private ResultActions upload(MockMultipartFile file) throws Exception {
        return mockMvc.perform(multipart(HttpMethod.PUT, "/api/v1/me/profile-image").file(file)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions saveWidgets(String widgets) throws Exception {
        return perform(put("/api/v1/me/home-settings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"widgets\": " + widgets + "}"));
    }

    private ResultActions perform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private User user(String localPart, String name) {
        User saved = User.createWithEmail(localPart + DOMAIN, "hash", name);
        saved.verifyEmail(LocalDateTime.now());
        return userRepository.save(saved);
    }

    private String bearer(User target) {
        return "Bearer " + jwtTokenProvider.createAccessToken(target.getId());
    }
}
