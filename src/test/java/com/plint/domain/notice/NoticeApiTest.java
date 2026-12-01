package com.plint.domain.notice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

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
 * 관리자 공지 (NOTICE-01 ~ 08, #148) · 내 정보의 operator
 */
@SpringBootTest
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
    // 운영자 계정은 이메일이 고정이라 DB에 이미 있으면 그대로 쓰고, 테스트가 만든 경우만 지움
    private boolean operatorCreated;
    private final List<Long> createdNotices = new ArrayList<>();

    @BeforeEach
    void setUp() {
        cleanUp();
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
        member = user("member", "한서윤");
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        createdNotices.forEach(id -> jdbcTemplate.update("DELETE FROM notices WHERE notice_id = ?", id));
        createdNotices.clear();
        jdbcTemplate.update("DELETE FROM notices WHERE created_by IN (" + users + ")");
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
        if (operatorCreated && operator != null) {
            jdbcTemplate.update("DELETE FROM notices WHERE created_by = ?", operator.getId());
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", operator.getId());
            operatorCreated = false;
        }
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
        mockMvc.perform(get("/api/v1/notices?size=11").header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/notices?size=10").header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.size").value(10));
        mockMvc.perform(get("/api/v1/notices")).andExpect(status().isUnauthorized());
    }

    @Test
    void 운영자는_공지를_고치고_지울_수_있고_읽음은_고쳐도_그대로() throws Exception {
        long id = create("NOTICE", "처음 제목");
        detail(member, id)
                .andExpect(jsonPath("$.data.updatedAt").doesNotExist());

        edit(operator, id, "{\"kind\": \"MAINTENANCE\", \"title\": \"고친 제목\", \"content\": \"고친 본문\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hidden").value(false))
                .andExpect(jsonPath("$.data.kind").value("MAINTENANCE"))
                .andExpect(jsonPath("$.data.title").value("고친 제목"))
                .andExpect(jsonPath("$.data.content").value("고친 본문"))
                .andExpect(jsonPath("$.data.updatedAt").isNotEmpty());
        detail(member, id)
                .andExpect(jsonPath("$.data.title").value("고친 제목"))
                .andExpect(jsonPath("$.data.updatedAt").isNotEmpty());
        // 고쳐도 member의 읽음은 남음
        Integer reads = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notice_reads WHERE notice_id = ? AND user_id = ?", Integer.class, id, member.getId());
        assertThat(reads).isEqualTo(1);

        mockMvc.perform(delete("/api/v1/notices/" + id).header(HttpHeaders.AUTHORIZATION, bearer(operator)))
                .andExpect(status().isOk());
        detail(member, id).andExpect(status().isNotFound());
        Integer left = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notice_reads WHERE notice_id = ?", Integer.class, id);
        assertThat(left).isZero();
    }

    @Test
    void 공지_수정_삭제는_운영자가_아니면_403_없는_공지는_404() throws Exception {
        long id = create("NOTICE", "제목");
        String body = "{\"kind\": \"NOTICE\", \"title\": \"바꿈\", \"content\": \"본문\"}";

        edit(member, id, body)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOTICE_403_NOT_OPERATOR"))
                .andExpect(jsonPath("$.message").value("Plint 운영자만 공지를 관리할 수 있습니다."));
        mockMvc.perform(delete("/api/v1/notices/" + id).header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOTICE_403_NOT_OPERATOR"));

        edit(operator, 999999999L, body)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTICE_404_NOT_FOUND"));
        mockMvc.perform(delete("/api/v1/notices/999999999").header(HttpHeaders.AUTHORIZATION, bearer(operator)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTICE_404_NOT_FOUND"));
        edit(operator, id, "{\"kind\": \"EVENT\", \"title\": \"바꿈\", \"content\": \"본문\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void 숨긴_공지는_사용자_화면에서만_빠지고_다시_보이면_돌아온다() throws Exception {
        long shown = create("NOTICE", "보이는 공지");
        long hidden = create("UPDATE", "숨길 공지");

        hide(operator, hidden, true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.noticeId").value(hidden))
                .andExpect(jsonPath("$.data.hidden").value(true));

        // 사용자 화면: 목록 · newCount · 상세에서 빠짐 (운영자도 같음)
        for (User user : List.of(member, operator)) {
            list(user)
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.newCount").value(1))
                    .andExpect(jsonPath("$.data.items[*].noticeId", contains((int) shown)));
            detail(user, hidden)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOTICE_404_NOT_FOUND"));
        }

        // 운영자 화면: 숨긴 공지 포함
        adminList(operator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.items[*].noticeId", contains((int) hidden, (int) shown)))
                .andExpect(jsonPath("$.data.items[0].hidden").value(true))
                .andExpect(jsonPath("$.data.items[0].kind").value("UPDATE"))
                .andExpect(jsonPath("$.data.items[0].updatedAt").doesNotExist())
                .andExpect(jsonPath("$.data.items[1].hidden").value(false));
        adminDetail(operator, hidden)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").value("본문"))
                .andExpect(jsonPath("$.data.hidden").value(true));

        // 숨긴 공지도 고칠 수 있고 숨김은 그대로
        edit(operator, hidden, "{\"kind\": \"UPDATE\", \"title\": \"숨긴 채 고침\", \"content\": \"본문\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hidden").value(true))
                .andExpect(jsonPath("$.data.updatedAt").isNotEmpty());
        list(member).andExpect(jsonPath("$.data.totalElements").value(1));

        // 다시 보이면 돌아옴
        hide(operator, hidden, false).andExpect(jsonPath("$.data.hidden").value(false));
        list(member)
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.newCount").value(2));
        detail(member, hidden)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("숨긴 채 고침"));
    }

    @Test
    void 숨김과_운영자_화면은_운영자가_아니면_403_없는_공지는_404() throws Exception {
        long id = create("NOTICE", "제목");

        hide(member, id, true)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOTICE_403_NOT_OPERATOR"));
        adminList(member)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOTICE_403_NOT_OPERATOR"));
        adminDetail(member, id)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOTICE_403_NOT_OPERATOR"));

        hide(operator, 999999999L, true)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTICE_404_NOT_FOUND"));
        adminDetail(operator, 999999999L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTICE_404_NOT_FOUND"));
        mockMvc.perform(patch("/api/v1/notices/" + id + "/hidden")
                        .header(HttpHeaders.AUTHORIZATION, bearer(operator))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/admin/notices?size=11").header(HttpHeaders.AUTHORIZATION, bearer(operator)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 운영자는_제목_종류_숨김_날짜로_찾는다() throws Exception {
        long check = create("MAINTENANCE", "검색테스트 서버 점검");
        long update = create("UPDATE", "검색테스트 새 기능");
        create("NOTICE", "다른 안내");
        hide(operator, update, true).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE notices SET created_at = TIMESTAMPTZ '2026-10-15 23:30:00+09' WHERE notice_id = ?",
                check);
        String base = "/api/v1/admin/notices";

        admin(get(base).param("keyword", "검색테스트"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));
        admin(get(base).param("keyword", "검색테스트").param("kind", "UPDATE"))
                .andExpect(jsonPath("$.data.items[*].noticeId", contains((int) update)));
        admin(get(base).param("keyword", "검색테스트").param("hidden", "false"))
                .andExpect(jsonPath("$.data.items[*].noticeId", contains((int) check)));
        admin(get(base).param("keyword", "검색테스트").param("from", "2026-10-15").param("to", "2026-10-15"))
                .andExpect(jsonPath("$.data.items[*].noticeId", contains((int) check)));
        admin(get(base).param("kind", "EVENT")).andExpect(status().isBadRequest());
        admin(get(base).param("from", "2026-10-16").param("to", "2026-10-15")).andExpect(status().isBadRequest());
    }

    private ResultActions admin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(operator)));
    }

    @Test
    void 내_정보의_operator는_운영자만_true() throws Exception {
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, bearer(operator)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operator").value(true));
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operator").value(false));
    }

    private ResultActions hide(User user, long id, boolean hidden) throws Exception {
        return mockMvc.perform(patch("/api/v1/notices/" + id + "/hidden")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"hidden\": " + hidden + "}"));
    }

    private ResultActions adminList(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/admin/notices").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions adminDetail(User user, long id) throws Exception {
        return mockMvc.perform(get("/api/v1/admin/notices/" + id).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions detail(User user, long id) throws Exception {
        return mockMvc.perform(get("/api/v1/notices/" + id).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions edit(User user, long id, String body) throws Exception {
        return mockMvc.perform(put("/api/v1/notices/" + id)
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private long create(String kind, String title) throws Exception {
        String body = post(operator, "{\"kind\": \"%s\", \"title\": \"%s\", \"content\": \"본문\"}".formatted(kind, title))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"noticeId\":(\\d+).*", "$1"));
        createdNotices.add(id);
        return id;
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
