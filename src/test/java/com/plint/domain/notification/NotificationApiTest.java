package com.plint.domain.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

import com.plint.domain.notification.service.NotificationTypes;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 알림 목록 (NOTI-01) · 읽음 (NOTI-02) · 알림 종류 목록
 */
@SpringBootTest
@AutoConfigureMockMvc
class NotificationApiTest {

    private static final String DOMAIN = "@notilist.test.plint";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    private User me;
    private User other;

    @BeforeEach
    void setUp() {
        cleanUp();
        me = user("me", "한서윤");
        other = user("other", "박도현");
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void DB의_알림_종류마다_제목과_수신자_규칙이_있다() {
        String check = jdbcTemplate.queryForObject("""
                SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_notifications_type'
                """, String.class);
        List<String> types = new ArrayList<>();
        Matcher matcher = Pattern.compile("'([A-Z_]+)'").matcher(check);
        while (matcher.find()) {
            types.add(matcher.group(1));
        }
        assertThat(NotificationTypes.SPECS).extracting(NotificationTypes.Spec::type)
                .containsExactlyInAnyOrderElementsOf(types);
    }

    @Test
    void 내_알림을_최신순으로_제목과_링크를_붙여_보여준다() throws Exception {
        long first = notification(me, "ISSUE_ASSIGNED", """
                {"issueId": 51, "label": "I-05", "title": "가입 시간", "projectId": 7}""", "2026-11-01 09:00");
        long second = notification(me, "TASK_ASSIGNED", """
                {"taskId": 88, "label": "T-08", "title": "가입 폼 UI", "projectId": 7}""", "2026-11-02 09:00");
        notification(me, "ADMIN_CHANGED", "{\"role\": \"PROPOSER\"}", "2026-11-03 09:00");
        notification(other, "TASK_ASSIGNED", "{\"taskId\": 1}", "2026-11-04 09:00");

        mockMvc.perform(get("/api/v1/me/notifications").param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unread").value(3))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.items[0].type").value("ADMIN_CHANGED"))
                .andExpect(jsonPath("$.data.items[0].title").value("관리자 권한이 해제됐어요"))
                .andExpect(jsonPath("$.data.items[0].link.screen").value("TEAM_MEMBERS"))
                .andExpect(jsonPath("$.data.items[1].notificationId").value(second))
                .andExpect(jsonPath("$.data.items[1].title").value("T-08 가입 폼 UI 태스크를 맡았어요"))
                .andExpect(jsonPath("$.data.items[1].link.screen").value("TASK"))
                .andExpect(jsonPath("$.data.items[1].link.taskId").value(88))
                .andExpect(jsonPath("$.data.items[1].link.projectId").value(7))
                .andExpect(jsonPath("$.data.items[1].read").value(false))
                .andExpect(jsonPath("$.data.items[1].createdAt").value("2026-11-02T09:00:00+09:00"));

        mockMvc.perform(post("/api/v1/me/notifications/read")
                        .header(HttpHeaders.AUTHORIZATION, bearer(me))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [%d, %d]}".formatted(first, second)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unread").value(1));

        mockMvc.perform(get("/api/v1/me/notifications").param("unreadOnly", "true")
                        .header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].type").value("ADMIN_CHANGED"));

        // 남의 알림 id는 무시, 본문 없이 보내면 내 알림 전부
        mockMvc.perform(post("/api/v1/me/notifications/read").header(HttpHeaders.AUTHORIZATION, bearer(other))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\": [%d]}".formatted(first)))
                .andExpect(jsonPath("$.data.unread").value(1));
        mockMvc.perform(post("/api/v1/me/notifications/read").header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unread").value(0));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND read_at IS NULL",
                Integer.class, other.getId())).isEqualTo(1);
    }

    @Test
    void 잘못된_페이지는_400_로그인_안_하면_401() throws Exception {
        mockMvc.perform(get("/api/v1/me/notifications").param("page", "0")
                        .header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/me/notifications").param("size", "101")
                        .header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/me/notifications")).andExpect(status().isUnauthorized());
    }

    private long notification(User user, String type, String payload, String createdAt) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO notifications (user_id, type, payload, created_at)
                VALUES (?, ?, CAST(? AS jsonb), CAST(? AS timestamp) AT TIME ZONE 'Asia/Seoul') RETURNING notification_id
                """, Long.class, user.getId(), type, payload, createdAt);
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
