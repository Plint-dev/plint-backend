package com.plint.domain.notice;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 관리자 공지 (NOTICE-01 ~ 03, #148)
 */
@SpringBootTest(properties = "plint.operator-emails=Ops@notice.test.plint, other@example.com")
@AutoConfigureMockMvc
class NoticeApiTest {

    private static final String DOMAIN = "@notice.test.plint";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    private User operator;
    private User member;

    @BeforeEach
    void setUp() {
        cleanUp();
        operator = user("ops", "운영자");
        member = user("member", "한서윤");
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        jdbcTemplate.update("DELETE FROM notices WHERE created_by IN (" + users + ")");
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 운영자가_올린_공지를_누구나_보고_연_공지만_읽음이_된다() throws Exception {
        long old = create("NOTICE", "지난 안내");
        jdbcTemplate.update("UPDATE notices SET created_at = now() - interval '8 days' WHERE notice_id = ?", old);
        long update = create("UPDATE", "버전 비교 화면이 바뀌었어요");
        long maintenance = create("MAINTENANCE", "11/20 새벽 점검");
        jdbcTemplate.update("UPDATE notices SET created_at = now() - interval '1 day' WHERE notice_id = ?", update);

        list(member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.newCount").value(2))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.items[*].noticeId", contains((int) maintenance, (int) update, (int) old)))
                .andExpect(jsonPath("$.data.items[0].kind").value("MAINTENANCE"))
                .andExpect(jsonPath("$.data.items[0].isNew").value(true))
                .andExpect(jsonPath("$.data.items[2].read").value(false))
                // 8일 지난 공지는 안 읽어도 N 없음
                .andExpect(jsonPath("$.data.items[2].isNew").value(false));

        mockMvc.perform(get("/api/v1/notices/" + update).header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("버전 비교 화면이 바뀌었어요"))
                .andExpect(jsonPath("$.data.content").value("본문"));

        list(member)
                .andExpect(jsonPath("$.data.newCount").value(1))
                .andExpect(jsonPath("$.data.items[1].read").value(true))
                .andExpect(jsonPath("$.data.items[1].isNew").value(false));
        // 다른 사람의 읽음은 그대로
        list(operator).andExpect(jsonPath("$.data.newCount").value(2));
    }

    @Test
    void 운영자가_아니면_403_입력이_틀리면_400_없는_공지는_404() throws Exception {
        post(member, "{\"kind\": \"NOTICE\", \"title\": \"제목\", \"content\": \"본문\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOTICE_403_NOT_OPERATOR"));
        post(operator, "{\"kind\": \"EVENT\", \"title\": \"제목\", \"content\": \"본문\"}").andExpect(status().isBadRequest());
        post(operator, "{\"kind\": \"NOTICE\", \"title\": \" \", \"content\": \"본문\"}").andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/notices/999999999").header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTICE_404_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/notices?size=51").header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/notices")).andExpect(status().isUnauthorized());
    }

    private long create(String kind, String title) throws Exception {
        String body = post(operator, "{\"kind\": \"%s\", \"title\": \"%s\", \"content\": \"본문\"}".formatted(kind, title))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"noticeId\":(\\d+).*", "$1"));
    }

    private ResultActions post(User user, String body) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/notices")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions list(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/notices").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private String bearer(User user) {
        return "Bearer " + jwtTokenProvider.createAccessToken(user.getId());
    }
}
