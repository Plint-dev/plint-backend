package com.plint.domain.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.PlintOperator;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.util.KstTime;

/**
 * 모집 공고 신고 (MAT-26). 팀: 대표 · 멤버. 팀 밖: 지원자 두 명
 */
@SpringBootTest
@AutoConfigureMockMvc
class JobPostReportApiTest {

    private static final String DOMAIN = "@jobpostreport.test.plint";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    private User owner;
    private User member;
    private User seeker;
    private User other;
    private long teamId;
    private User operator;
    // 운영자 계정은 이메일이 고정이라 DB에 이미 있으면 그대로 쓰고, 테스트가 만든 경우만 지움
    private boolean operatorCreated;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = team(owner, "그로서리랩");
        member = user("member", "정개발");
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, false, false, 'ACTIVE', now(), now())
                """, teamId, member.getId());
        seeker = user("seeker", "임도윤");
        other = user("other", "박지원");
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
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM notifications WHERE type = 'OPERATOR_NEW_REPORT' AND (payload ->> 'postId')::bigint "
                    + "IN (SELECT job_post_id FROM job_posts WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM job_posts WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
        if (operatorCreated && operator != null) {
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", operator.getId());
            operatorCreated = false;
        }
    }

    @Test
    void 팀_밖의_사람은_공고를_신고할_수_있고_사유가_저장된다() throws Exception {
        long postId = postId(true);

        long reportId = data(report(seeker, postId, "{\"reason\": \"  연락처로 외부 결제를 유도해요.  \"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.reportId").isNumber())).get("reportId").asLong();

        assertThat(jdbcTemplate.queryForObject("SELECT reason FROM job_post_reports WHERE job_post_report_id = ?",
                String.class, reportId)).isEqualTo("연락처로 외부 결제를 유도해요.");
        assertThat(jdbcTemplate.queryForObject("SELECT user_id FROM job_post_reports WHERE job_post_report_id = ?",
                Long.class, reportId)).isEqualTo(seeker.getId());
    }

    @Test
    void 사유는_비우거나_보내지_않아도_된다() throws Exception {
        long postId = postId(true);

        report(seeker, postId, "{\"reason\": null}").andExpect(status().isCreated());
        report(other, postId, "{}").andExpect(status().isCreated());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM job_post_reports WHERE job_post_id = ? AND reason IS NULL", Integer.class,
                postId)).isEqualTo(2);
    }

    @Test
    void 같은_공고를_두_번_신고하면_409() throws Exception {
        long postId = postId(true);

        report(seeker, postId, "{\"reason\": \"허위 공고\"}").andExpect(status().isCreated());
        report(seeker, postId, "{\"reason\": \"다시\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_ALREADY_REPORTED"));
        // 다른 사람은 신고할 수 있음
        report(other, postId, "{}").andExpect(status().isCreated());
    }

    @Test
    void 우리_팀_공고는_신고할_수_없다() throws Exception {
        long postId = postId(true);

        report(owner, postId, "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MATCH_403_OWN_POST_REPORT"));
        report(member, postId, "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MATCH_403_OWN_POST_REPORT"));
    }

    @Test
    void 없거나_삭제했거나_임시_저장한_공고는_404() throws Exception {
        report(seeker, 999_999_999L, "{}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MATCH_404_POST_NOT_FOUND"));

        long draftId = postId(false);
        report(seeker, draftId, "{}").andExpect(status().isNotFound());

        long postId = postId(true);
        perform(delete("/api/v1/job-posts/" + postId), owner).andExpect(status().isOk());
        report(seeker, postId, "{}").andExpect(status().isNotFound());
    }

    @Test
    void 사유는_500자까지() throws Exception {
        long postId = postId(true);

        report(seeker, postId, "{\"reason\": \"" + "가".repeat(501) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
        report(seeker, postId, "{\"reason\": \"" + "가".repeat(500) + "\"}").andExpect(status().isCreated());
    }

    @Test
    void 신고해도_공고_팀에_알림을_만들지_않는다() throws Exception {
        long postId = postId(true);
        int before = notifications();

        report(seeker, postId, "{}").andExpect(status().isCreated());

        assertThat(notifications()).isEqualTo(before);
    }

    @Test
    void 운영자는_신고_목록을_최신순으로_보고_그_외는_403() throws Exception {
        long postId = postId(true);
        report(seeker, postId, "{\"reason\": \"허위 공고\"}").andExpect(status().isCreated());
        report(other, postId, "{}").andExpect(status().isCreated());

        long total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM job_post_reports", Long.class);
        perform(get("/api/v1/admin/job-post-reports"), operator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(total))
                // 방금 신고한 두 건이 맨 위 (최신순)
                .andExpect(jsonPath("$.data.items[0].postId").value(postId))
                .andExpect(jsonPath("$.data.items[0].reporterEmail").value("other" + DOMAIN))
                .andExpect(jsonPath("$.data.items[0].reason").isEmpty())
                .andExpect(jsonPath("$.data.items[0].reportCount").value(2))
                .andExpect(jsonPath("$.data.items[0].postTitle").value("QA 팀원 모집"))
                .andExpect(jsonPath("$.data.items[0].teamName").value("그로서리랩"))
                .andExpect(jsonPath("$.data.items[0].postStatus").value("OPEN"))
                .andExpect(jsonPath("$.data.items[1].reason").value("허위 공고"));

        perform(get("/api/v1/admin/job-post-reports"), seeker).andExpect(status().isForbidden());
        perform(get("/api/v1/admin/job-post-reports"), owner).andExpect(status().isForbidden());
        perform(get("/api/v1/admin/job-post-reports?size=21"), operator).andExpect(status().isBadRequest());
    }

    @Test
    void 운영자는_제목_팀_이름_신고자_이메일과_상태_날짜로_찾는다() throws Exception {
        long postId = postId(true);
        report(seeker, postId, "{\"reason\": \"허위 공고\"}").andExpect(status().isCreated());
        report(other, postId, "{}").andExpect(status().isCreated());
        jdbcTemplate.update("UPDATE job_post_reports SET created_at = TIMESTAMPTZ '2026-10-15 23:30:00+09' "
                + "WHERE job_post_id = ? AND user_id = ?", postId, seeker.getId());
        String base = "/api/v1/admin/job-post-reports";

        // 신고자 이메일 일부 (대소문자 무시)
        perform(get(base).param("keyword", ("SEEKER" + DOMAIN).toUpperCase()), operator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].reason").value("허위 공고"));
        // 이 테스트의 두 신고 (공통 도메인), 공고 상태
        perform(get(base).param("keyword", DOMAIN).param("status", "OPEN"), operator)
                .andExpect(jsonPath("$.data.totalElements").value(2));
        perform(get(base).param("keyword", DOMAIN).param("status", "CLOSED"), operator)
                .andExpect(jsonPath("$.data.totalElements").value(0));
        // 서울 날짜, 시작 · 끝 포함
        perform(get(base).param("keyword", DOMAIN).param("from", "2026-10-15").param("to", "2026-10-15"), operator)
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].reporterEmail").value("seeker" + DOMAIN));
        perform(get(base).param("keyword", DOMAIN).param("from", "2026-10-16"), operator)
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].reporterEmail").value("other" + DOMAIN));

        // 신고 많은 공고 먼저 (같은 수면 최신순)
        long newer = postId(true);
        report(seeker, newer, "{}").andExpect(status().isCreated());
        perform(get(base).param("keyword", DOMAIN), operator)
                .andExpect(jsonPath("$.data.items[0].postId").value(newer));
        perform(get(base).param("keyword", DOMAIN).param("sort", "MOST_REPORTED"), operator)
                .andExpect(jsonPath("$.data.items[0].postId").value(postId))
                .andExpect(jsonPath("$.data.items[0].reportCount").value(2))
                .andExpect(jsonPath("$.data.items[2].postId").value(newer));
        perform(get(base).param("sort", "COUNT"), operator).andExpect(status().isBadRequest());

        perform(get(base).param("status", "HIDDEN"), operator).andExpect(status().isBadRequest());
        perform(get(base).param("from", "2026-10-16").param("to", "2026-10-15"), operator)
                .andExpect(status().isBadRequest());
    }

    @Test
    void 신고하면_운영자에게_팀_이름과_누적_신고_수로_알린다() throws Exception {
        long postId = postId(true);
        report(seeker, postId, "{}").andExpect(status().isCreated());
        report(other, postId, "{}").andExpect(status().isCreated());

        List<String> payloads = jdbcTemplate.queryForList(
                "SELECT payload::text FROM notifications WHERE user_id = ? AND type = 'OPERATOR_NEW_REPORT' "
                        + "AND (payload ->> 'postId')::bigint = ? ORDER BY notification_id", String.class,
                operator.getId(), postId);
        assertThat(payloads).hasSize(2);
        assertThat(payloads.get(1)).contains("\"teamName\": \"그로서리랩\"").contains("\"reportCount\": 2");
    }

    private int notifications() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id IN (?, ?)",
                Integer.class, owner.getId(), member.getId());
    }

    private long postId(boolean publish) throws Exception {
        LocalDate today = LocalDate.now(KstTime.ZONE);
        String body = """
                {"roles": [{"role": "QA", "headcount": 1}], "title": "QA 팀원 모집", "intro": "기획을 함께 검수할 사람을 찾아요.",
                 "periodStart": "2027-01", "periodEnd": "2027-04",
                 "workType": "ONLINE", "skills": ["테스트 설계"], "hasInterview": false,
                 "deadline": "%s", "publish": %s}
                """.formatted(today.plusDays(5), publish);
        return data(perform(post("/api/v1/teams/" + teamId + "/job-posts").contentType(MediaType.APPLICATION_JSON)
                .content(body), owner).andExpect(status().isCreated())).get("postId").asLong();
    }

    private ResultActions report(User user, long postId, String body) throws Exception {
        return perform(post("/api/v1/job-posts/" + postId + "/reports").contentType(MediaType.APPLICATION_JSON)
                .content(body), user);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, User user) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(user.getId())));
    }

    private long team(User user, String name) throws Exception {
        return data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"" + name + "\"}"), user)).get("teamId").asLong();
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }
}
