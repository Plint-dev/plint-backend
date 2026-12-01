package com.plint.domain.servicefeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.plint.global.security.PlintOperator;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * Plint 서비스 피드백 (마이페이지에서 보내기 · 내가 보낸 목록 · 운영자 목록)
 */
@SpringBootTest
@AutoConfigureMockMvc
class ServiceFeedbackApiTest {

    private static final String DOMAIN = "@service-feedback.test.plint";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    private User member;
    private User other;
    private User operator;
    // 운영자 계정은 이메일이 고정이라 DB에 이미 있으면 그대로 쓰고, 테스트가 만든 경우만 지움
    private boolean operatorCreated;

    @BeforeEach
    void setUp() {
        cleanUp();
        member = user("member", "한서윤");
        other = user("other", "김지우");
        operator = userRepository.findAll().stream()
                .filter(user -> PlintOperator.is(user.getEmail()))
                .findFirst()
                .orElse(null);
        operatorCreated = operator == null;
        if (operatorCreated) {
            User created = User.createWithEmail(PlintOperator.EMAIL, "hash", "Plint 운영팀");
            created.verifyEmail(LocalDateTime.now());
            operator = userRepository.save(created);
        }
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM notifications WHERE type = 'OPERATOR_NEW_FEEDBACK' "
                + "AND (payload ->> 'serviceFeedbackId')::bigint IN (SELECT service_feedback_id FROM service_feedbacks "
                + "WHERE user_id IN (SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'))");
        jdbcTemplate.update("DELETE FROM service_feedbacks WHERE user_id IN "
                + "(SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "')");
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
        if (operatorCreated && operator != null) {
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", operator.getId());
            operatorCreated = false;
        }
    }

    @Test
    void 보낸_피드백은_내_목록에만_보이고_운영자는_모두_본다() throws Exception {
        send(member, "INCONVENIENT", "  이슈 화면에서 결정 사유를 찾기 어려워요  ")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.serviceFeedbackId").isNumber());
        send(member, "SUGGESTION", "프로젝트를 보관할 수 있으면 좋겠어요").andExpect(status().isCreated());
        send(member, "ETC", "잘 쓰고 있어요").andExpect(status().isCreated());
        send(other, "BUG", "초대 메일이 다시 안 와요").andExpect(status().isCreated());

        mine(member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].kind").value("ETC"))
                .andExpect(jsonPath("$.data[2].content").value("이슈 화면에서 결정 사유를 찾기 어려워요"));
        mine(other).andExpect(jsonPath("$.data.length()").value(1));

        long before = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM service_feedbacks", Long.class);
        adminList(operator, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(before))
                .andExpect(jsonPath("$.data.items[0].kind").value("BUG"))
                .andExpect(jsonPath("$.data.items[0].userEmail").value("other" + DOMAIN))
                .andExpect(jsonPath("$.data.items[0].userName").doesNotExist());
        // 종류로 거르기 · 오래된순
        adminList(operator, "?kind=SUGGESTION")
                .andExpect(jsonPath("$.data.totalElements").value(
                        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM service_feedbacks WHERE kind = 'SUGGESTION'", Long.class)))
                .andExpect(jsonPath("$.data.items[0].content").value("프로젝트를 보관할 수 있으면 좋겠어요"));
        adminList(operator, "?sort=OLDEST&size=20&page=" + Math.max(1, (before + 19) / 20))
                .andExpect(status().isOk());
        adminList(operator, "?kind=PRAISE").andExpect(status().isBadRequest());
        adminList(operator, "?sort=NAME").andExpect(status().isBadRequest());
        adminList(member, "").andExpect(status().isForbidden());
        adminList(operator, "?size=21").andExpect(status().isBadRequest());
    }

    @Test
    void 운영자는_작성자_이메일_일부와_날짜로_찾는다() throws Exception {
        send(member, "BUG", "회원 버그").andExpect(status().isCreated());
        send(other, "BUG", "다른 사람 버그").andExpect(status().isCreated());
        send(other, "ETC", "지난달 의견").andExpect(status().isCreated());
        jdbcTemplate.update("UPDATE service_feedbacks SET created_at = TIMESTAMPTZ '2026-10-15 23:30:00+09' "
                + "WHERE content = '지난달 의견'");

        // 이메일 일부 · 대소문자 무시
        adminList(operator, "?email=" + ("OTHER" + DOMAIN).toUpperCase())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));
        adminList(operator, "?email=other" + DOMAIN + "&kind=BUG")
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].content").value("다른 사람 버그"));
        // %는 글자 그대로 찾음
        adminList(operator, "?email=%25").andExpect(jsonPath("$.data.totalElements").value(0));
        // 서울 날짜 기준, 시작 · 끝 날짜 포함
        adminList(operator, "?email=other" + DOMAIN + "&from=2026-10-15&to=2026-10-15")
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].content").value("지난달 의견"));
        adminList(operator, "?email=other" + DOMAIN + "&from=2026-10-16")
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].content").value("다른 사람 버그"));
        adminList(operator, "?from=2026-10-16&to=2026-10-15").andExpect(status().isBadRequest());
        adminList(operator, "?from=10-15").andExpect(status().isBadRequest());
    }

    @Test
    void 피드백을_보내면_운영자에게_종류와_함께_알린다() throws Exception {
        long id = jdbcTemplate.queryForObject("SELECT COALESCE(MAX(service_feedback_id), 0) FROM service_feedbacks",
                Long.class);
        send(member, "BUG", "버튼이 안 눌려요").andExpect(status().isCreated());

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ? "
                        + "AND type = 'OPERATOR_NEW_FEEDBACK' AND (payload ->> 'serviceFeedbackId')::bigint > ? "
                        + "AND payload ->> 'kind' = 'BUG'", Long.class, operator.getId(), id))
                .isEqualTo(1L);
    }

    @Test
    void 피드백_입력_검사() throws Exception {
        send(member, "PRAISE", "좋아요").andExpect(status().isBadRequest());
        send(member, "BUG", "   ").andExpect(status().isBadRequest());
        send(member, "BUG", "가".repeat(2001)).andExpect(status().isBadRequest());
        mine(member).andExpect(jsonPath("$.data.length()").value(0));
    }

    private ResultActions send(User user, String kind, String content) throws Exception {
        return mockMvc.perform(post("/api/v1/service-feedbacks")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\": \"" + kind + "\", \"content\": \"" + content + "\"}"));
    }

    private ResultActions mine(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/service-feedbacks/me").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions adminList(User user, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/admin/service-feedbacks" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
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
