package com.plint.domain.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.util.KstTime;

/**
 * 모집 공고 (MAT-01 ~ 06). 팀: 대표 · 관리자(대표 아님). 팀 밖: QA 지원자(프로필 있음)
 */
@SpringBootTest
@AutoConfigureMockMvc
class JobPostApiTest {

    private static final String DOMAIN = "@jobpost.test.plint";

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
    private User admin;
    private User seeker;
    private long teamId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = team(owner, "그로서리랩");
        admin = user("admin", "정개발");
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, true, false, 'ACTIVE', now(), now())
                """, teamId, admin.getId());
        seeker = user("seeker", "임도윤");
        jdbcTemplate.update("""
                INSERT INTO applicant_profiles (user_id, title, roles, skills, work_type, is_default, created_at, updated_at)
                VALUES (?, '기본 프로필', '{QA}', '{테스트 설계,Postman,SQL}', 'ONLINE', true, now(), now())
                """, seeker.getId());
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM job_posts WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    // ---- MAT-01 · 02 · 04

    @Test
    void 대표가_공고를_올리면_우리_팀_공고와_상세에_보인다() throws Exception {
        long postId = data(create(owner, body("QA", "ONLINE", true))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("OPEN"))).get("postId").asLong();

        perform(get("/api/v1/teams/" + teamId + "/job-posts"), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].postId").value(postId))
                .andExpect(jsonPath("$.data[0].title").value("QA 함께할 팀원 모집"))
                .andExpect(jsonPath("$.data[0].roles[0].role").value("QA"))
                .andExpect(jsonPath("$.data[0].status").value("OPEN"))
                .andExpect(jsonPath("$.data[0].applicationCounts.APPLIED").value(0))
                .andExpect(jsonPath("$.data[0].applicationCounts.REJECTED").value(0));

        perform(get("/api/v1/job-posts/" + postId), seeker)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.teamName").value("그로서리랩"))
                .andExpect(jsonPath("$.data.title").value("QA 함께할 팀원 모집"))
                .andExpect(jsonPath("$.data.intro").value("기획을 함께 검수할 사람을 찾아요."))
                .andExpect(jsonPath("$.data.roles[0].postRoleId").isNumber())
                .andExpect(jsonPath("$.data.period.start").value("2027-01"))
                .andExpect(jsonPath("$.data.period.end").value("2027-04"))
                .andExpect(jsonPath("$.data.questions", contains("가장 기억에 남는 버그를 알려주세요.")))
                .andExpect(jsonPath("$.data.hasInterview").value(true))
                .andExpect(jsonPath("$.data.matchDetail.role").value(true))
                .andExpect(jsonPath("$.data.matchDetail.skills").value(true))
                .andExpect(jsonPath("$.data.matchDetail.workType").value(true))
                .andExpect(jsonPath("$.data.applied").value(false))
                .andExpect(jsonPath("$.data.isMyTeamPost").value(false))
                .andExpect(jsonPath("$.data.myTeamPost").doesNotExist());
        // 팀 멤버에게는 우리 팀 공고
        perform(get("/api/v1/job-posts/" + postId), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isMyTeamPost").value(true));
        perform(get("/api/v1/job-posts/" + postId), owner)
                .andExpect(jsonPath("$.data.isMyTeamPost").value(true));

        // 지원하면 applied, 지원자 수에 잡힘
        long roleId = jdbcTemplate.queryForObject("SELECT job_post_role_id FROM job_post_roles WHERE job_post_id = ?",
                Long.class, postId);
        jdbcTemplate.update("""
                INSERT INTO applications (job_post_role_id, applicant_id, status, consent_at, created_at)
                VALUES (?, ?, 'APPLIED', now(), now())
                """, roleId, seeker.getId());
        perform(get("/api/v1/job-posts/" + postId), seeker).andExpect(jsonPath("$.data.applied").value(true));
        perform(get("/api/v1/teams/" + teamId + "/job-posts"), owner)
                .andExpect(jsonPath("$.data[0].applicationCounts.APPLIED").value(1));
    }

    @Test
    void 대표만_공고를_쓰고_임시_저장은_빈_칸을_허용하고_팀_밖에는_안_보인다() throws Exception {
        create(admin, body("QA", "ONLINE", true)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
        create(seeker, body("QA", "ONLINE", true)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_403_NOT_MEMBER"));

        long draft = data(create(owner, "{\"intro\": \"아직 쓰는 중\", \"publish\": false}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))).get("postId").asLong();
        perform(get("/api/v1/job-posts/" + draft), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.isMyTeamPost").value(true));
        perform(get("/api/v1/job-posts/" + draft), seeker).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MATCH_404_POST_NOT_FOUND"));
        perform(get("/api/v1/teams/" + teamId + "/job-posts"), seeker).andExpect(status().isForbidden());
    }

    @Test
    void 공고_입력_검사() throws Exception {
        create(owner, "{\"intro\": \"소개\"}").andExpect(status().isBadRequest());
        create(owner, "{\"intro\": \"소개\", \"publish\": true}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("공고 제목을 입력해 주세요."));
        create(owner, "{\"title\": \"제목\", \"intro\": \"소개\", \"publish\": true}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("모집 역할을 하나 이상 골라 주세요."));
        create(owner, body("QA", "ONLINE", true).replace("\"questions\": [\"가장 기억에 남는 버그를 알려주세요.\"]",
                "\"questions\": [\"1\", \"2\", \"3\", \"4\"]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("팀 질문은 3개까지 넣을 수 있습니다."));
        create(owner, body("CEO", "ONLINE", true)).andExpect(status().isBadRequest());
        create(owner, body("QA", "SPACE", false)).andExpect(status().isBadRequest());
        create(owner, body("QA", "ONLINE", true).replace("\"2027-01\"", "\"2027-05\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("진행 기간의 시작 달이 끝 달보다 늦습니다."));
        create(owner, body("QA", "ONLINE", true).replace("\"2027-01\"", "\"2027-01-15\"")).andExpect(status().isBadRequest());
        create(owner, body("QA", "ONLINE", true).replace(today().plusDays(5).toString(), today().minusDays(1).toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("마감일")));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM job_posts WHERE team_id = ?", Integer.class, teamId))
                .isZero();
    }

    @Test
    void 팀은_공고를_여러_개_동시에_올릴_수_있고_우리_팀_공고는_게시_중_임시_저장_마감_순이다() throws Exception {
        long closed = postId(body("DESIGN", "ONLINE", true));
        update(owner, closed, "{\"status\": \"CLOSED\"}").andExpect(status().isOk());
        long qa = postId(body("QA", "ONLINE", true));
        long draft = postId(body("PLANNER", "ONLINE", false));
        long backend = postId(body("BACKEND", "ONLINE", true));
        // 임시 저장도 다른 공고가 게시 중이어도 올릴 수 있음
        long frontend = postId(body("FRONTEND", "ONLINE", false));
        update(owner, frontend, "{\"status\": \"OPEN\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"));

        perform(get("/api/v1/teams/" + teamId + "/job-posts"), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].postId",
                        contains((int) frontend, (int) backend, (int) qa, (int) draft, (int) closed)))
                .andExpect(jsonPath("$.data[*].status", contains("OPEN", "OPEN", "OPEN", "DRAFT", "CLOSED")))
                .andExpect(jsonPath("$.data[1].title").value("BACKEND 함께할 팀원 모집"));
        assertThat(ourIds(seeker, "roles=QA,BACKEND,FRONTEND&sort=latest")).containsExactly(frontend, backend, qa);
    }

    @Test
    void 올리는_공고는_제목이_있어야_하고_60자까지() throws Exception {
        String noTitle = body("QA", "ONLINE", true).replace("\"title\": \"QA 함께할 팀원 모집\",", "\"title\": \"  \",");
        create(owner, noTitle).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("공고 제목을 입력해 주세요."));
        create(owner, body("QA", "ONLINE", true).replace("QA 함께할 팀원 모집", "가".repeat(61)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("공고 제목은 60자까지 쓸 수 있습니다."));

        // 임시 저장은 비워도 되고, 올릴 때 검사
        long draft = postId(noTitle.replace("\"publish\": true", "\"publish\": false"));
        perform(get("/api/v1/job-posts/" + draft), owner).andExpect(jsonPath("$.data.title").value(nullValue()));
        update(owner, draft, "{\"status\": \"OPEN\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("공고 제목을 입력해 주세요."));
        update(owner, draft, "{\"status\": \"OPEN\", \"title\": \"  QA 팀원 구해요  \"}").andExpect(status().isOk());
        perform(get("/api/v1/job-posts/" + draft), seeker).andExpect(jsonPath("$.data.title").value("QA 팀원 구해요"));
        // 올린 공고에서 제목을 비울 수 없음
        update(owner, draft, "{\"title\": \"\"}").andExpect(status().isBadRequest());
        update(owner, draft, "{\"title\": \"QA 한 분 더\"}").andExpect(status().isOk());
        list(seeker, "").andExpect(jsonPath("$.data.items[0].title").value("QA 한 분 더"));
    }

    @Test
    void 올리는_공고는_기술_스택이_하나_이상_있어야_한다() throws Exception {
        String noSkills = body("QA", "ONLINE", true).replace("\"skills\": [\"테스트 설계\", \"Postman\"]", "\"skills\": [\" \"]");
        create(owner, noSkills).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("필요한 기술 스택을 최소 1개 이상 추가해 주세요."));
        create(owner, noSkills.replace("\"skills\": [\" \"], ", "")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("필요한 기술 스택을 최소 1개 이상 추가해 주세요."));

        // 임시 저장은 비워도 되고, 올릴 때 검사
        long draft = postId(noSkills.replace("\"publish\": true", "\"publish\": false"));
        update(owner, draft, "{\"status\": \"OPEN\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("필요한 기술 스택을 최소 1개 이상 추가해 주세요."));
        update(owner, draft, "{\"status\": \"OPEN\", \"skills\": [\"Postman\"]}").andExpect(status().isOk());
        // 올린 공고에서 모두 빼는 것도 안 됨
        update(owner, draft, "{\"skills\": []}").andExpect(status().isBadRequest());
    }

    // ---- MAT-03

    @Test
    void 목록은_모집_중인_공고를_모두_최신순으로_보여주고_고른_조건으로만_거른다() throws Exception {
        long best = postId(body("QA", "ONLINE", true));                                  // 3개 맞음
        long fewer = postIdIn(team(owner, "반찬연구소"), body("QA", "OFFLINE", true));      // 역할 · 기술만
        long design = postIdIn(team(owner, "디자인랩"), body("DESIGN", "ONLINE", true));   // 내 역할 아니어도 보임
        long draft = postId(body("QA", "ONLINE", false));                                // 임시 저장 → 빠짐
        long expired = postIdIn(team(owner, "지난랩"), body("QA", "ONLINE", true));
        jdbcTemplate.update("UPDATE job_posts SET deadline = ? WHERE job_post_id = ?", today().minusDays(1), expired);
        long closed = postIdIn(team(owner, "마감랩"), body("QA", "ONLINE", true));
        update(owner, closed, "{\"status\": \"CLOSED\"}").andExpect(status().isOk());
        jdbcTemplate.update("UPDATE job_posts SET created_at = CAST(? AS timestamp) AT TIME ZONE 'Asia/Seoul' WHERE job_post_id = ?",
                "2026-11-02 09:00:00", best);

        // 기본: 프로필로 거르지 않고 최신순 (다른 테스트 공고가 섞일 수 있어 우리 팀 공고만 비교)
        list(seeker, "").andExpect(status().isOk());
        assertThat(ourIds(seeker, "")).containsExactly(design, fewer, best);
        JsonNode bestItem = item(seeker, "q=그로서리랩", best);
        assertThat(bestItem.get("teamName").asString()).isEqualTo("그로서리랩");
        assertThat(bestItem.get("match").get("matched").asInt()).isEqualTo(3);
        assertThat(bestItem.get("match").get("total").asInt()).isEqualTo(3);
        assertThat(bestItem.get("createdAt").asString()).isEqualTo("2026-11-02T09:00:00+09:00");
        assertThat(bestItem.get("viewCount").asInt()).isZero();

        // 정렬
        assertThat(ourIds(seeker, "sort=oldest")).containsExactly(best, fewer, design);
        assertThat(ourIds(seeker, "sort=match").getFirst()).isEqualTo(best);
        list(seeker, "sort=latest&size=1")
                .andExpect(jsonPath("$.data.items[*].postId", contains((int) design)))
                .andExpect(jsonPath("$.data.size").value(1));
        list(seeker, "sort=popular").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("정렬 값이 올바르지 않습니다."));

        // 조회순: 다른 팀 사람이 볼 때만 셈
        perform(get("/api/v1/job-posts/" + fewer), seeker).andExpect(status().isOk());
        perform(get("/api/v1/job-posts/" + fewer), seeker).andExpect(status().isOk());
        perform(get("/api/v1/job-posts/" + best), seeker).andExpect(status().isOk());
        perform(get("/api/v1/job-posts/" + design), owner).andExpect(status().isOk());
        assertThat(ourIds(seeker, "sort=views")).containsExactly(fewer, best, design);
        assertThat(item(seeker, "q=반찬연구소", fewer).get("viewCount").asInt()).isEqualTo(2);
        assertThat(item(seeker, "q=디자인랩", design).get("viewCount").asInt()).isZero();

        // 필터는 여러 개 가능 (하나라도 맞으면), 온 · 오프라인 모두인 공고는 어느 쪽이든 보임
        assertThat(ourIds(seeker, "roles=DESIGN")).containsExactly(design);
        assertThat(ourIds(seeker, "roles=QA,DESIGN")).containsExactly(design, fewer, best);
        assertThat(ourIds(seeker, "workTypes=OFFLINE")).containsExactly(fewer);
        assertThat(ourIds(seeker, "workTypes=ONLINE,OFFLINE")).containsExactly(design, fewer, best);
        jdbcTemplate.update("UPDATE job_posts SET work_type = 'BOTH' WHERE job_post_id = ?", design);
        assertThat(ourIds(seeker, "workTypes=OFFLINE")).containsExactly(design, fewer);
        list(seeker, "workTypes=REMOTE").andExpect(status().isBadRequest());
        assertThat(ourIds(seeker, "skills=postman,React")).containsExactly(design, fewer, best);
        assertThat(ourIds(seeker, "skills=React")).isEmpty();

        // 검색: 제목 · 팀 이름
        assertThat(ourIds(seeker, "q=반찬")).containsExactly(fewer);
        list(seeker, "q=없는말없는말").andExpect(jsonPath("$.data.totalElements").value(0));
        assertThat(draft).isPositive();
    }

    // ---- MAT-05 · 06

    @Test
    void 임시_저장을_올리고_마감하면_더_고칠_수_없다() throws Exception {
        long postId = postId("{\"intro\": \"쓰는 중\", \"publish\": false}");
        update(owner, postId, "{\"status\": \"OPEN\"}").andExpect(status().isBadRequest());
        update(admin, postId, "{\"intro\": \"바꿈\"}").andExpect(status().isForbidden());

        update(owner, postId, body("QA", "ONLINE", true).replace("\"publish\": true", "\"status\": \"OPEN\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"));
        update(owner, postId, "{\"status\": \"DRAFT\"}").andExpect(status().isBadRequest());
        // 기간은 보낸 칸만 바뀜 (null = 미정), 안 보낸 끝 달은 그대로
        update(owner, postId, "{\"periodStart\": null, \"roles\": [{\"role\": \"QA\", \"headcount\": 2}, "
                + "{\"role\": \"BACKEND\", \"headcount\": 1}]}")
                .andExpect(status().isOk());
        perform(get("/api/v1/job-posts/" + postId), owner)
                .andExpect(jsonPath("$.data.period.start").doesNotExist())
                .andExpect(jsonPath("$.data.period.end").value("2027-04"))
                .andExpect(jsonPath("$.data.intro").value("기획을 함께 검수할 사람을 찾아요."))
                .andExpect(jsonPath("$.data.roles[*].role", contains("QA", "BACKEND")))
                .andExpect(jsonPath("$.data.roles[0].headcount").value(2));

        // 지원자가 있는 역할은 못 뺌
        long qaRole = jdbcTemplate.queryForObject(
                "SELECT job_post_role_id FROM job_post_roles WHERE job_post_id = ? AND role = 'QA'", Long.class, postId);
        jdbcTemplate.update("""
                INSERT INTO applications (job_post_role_id, applicant_id, status, consent_at, created_at)
                VALUES (?, ?, 'APPLIED', now(), now())
                """, qaRole, seeker.getId());
        update(owner, postId, "{\"roles\": [{\"role\": \"BACKEND\", \"headcount\": 1}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("QA")));

        update(owner, postId, "{\"status\": \"CLOSED\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));
        perform(get("/api/v1/job-posts/" + postId), owner)
                .andExpect(jsonPath("$.data.period.end").value("2027-04"));
        update(owner, postId, "{\"intro\": \"다시\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MATCH_409_POST_CLOSED"));
    }

    @Test
    void 기간은_미정이어도_올릴_수_있다() throws Exception {
        long postId = postId(body("QA", "ONLINE", true).replace("\"periodStart\": \"2027-01\", \"periodEnd\": \"2027-04\",", ""));

        perform(get("/api/v1/job-posts/" + postId), owner)
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.period.start").doesNotExist())
                .andExpect(jsonPath("$.data.period.end").doesNotExist());
    }

    @Test
    void 공고를_지우면_지원서도_지워진다() throws Exception {
        long postId = postId(body("QA", "ONLINE", true));
        long roleId = jdbcTemplate.queryForObject("SELECT job_post_role_id FROM job_post_roles WHERE job_post_id = ?",
                Long.class, postId);
        jdbcTemplate.update("""
                INSERT INTO applications (job_post_role_id, applicant_id, status, consent_at, created_at)
                VALUES (?, ?, 'APPLIED', now(), now())
                """, roleId, seeker.getId());

        perform(delete("/api/v1/job-posts/" + postId), admin).andExpect(status().isForbidden());
        perform(delete("/api/v1/job-posts/" + postId), owner).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM applications WHERE applicant_id = ?", Integer.class,
                seeker.getId())).isZero();
        perform(get("/api/v1/job-posts/" + postId), owner).andExpect(status().isNotFound());
        perform(delete("/api/v1/job-posts/" + postId), owner).andExpect(status().isNotFound());
    }

    private static String body(String role, String workType, boolean publish) {
        LocalDate today = today();
        return """
                {"roles": [{"role": "%s", "headcount": 1}], "title": "%s 함께할 팀원 모집",
                 "intro": "기획을 함께 검수할 사람을 찾아요.",
                 "periodStart": "2027-01", "periodEnd": "2027-04",
                 "workType": "%s", "skills": ["테스트 설계", "Postman"],
                 "questions": ["가장 기억에 남는 버그를 알려주세요."], "hasInterview": true,
                 "deadline": "%s", "publish": %s}
                """.formatted(role, role, workType, today.plusDays(5),
                publish);
    }

    private long postId(String body) throws Exception {
        return data(create(owner, body).andExpect(status().isCreated())).get("postId").asLong();
    }

    private long postIdIn(long otherTeamId, String body) throws Exception {
        return data(perform(post("/api/v1/teams/" + otherTeamId + "/job-posts").contentType(MediaType.APPLICATION_JSON)
                .content(body), owner).andExpect(status().isCreated())).get("postId").asLong();
    }

    private ResultActions create(User user, String body) throws Exception {
        return perform(post("/api/v1/teams/" + teamId + "/job-posts").contentType(MediaType.APPLICATION_JSON)
                .content(body), user);
    }

    private ResultActions update(User user, long postId, String body) throws Exception {
        return perform(patch("/api/v1/job-posts/" + postId).contentType(MediaType.APPLICATION_JSON).content(body), user);
    }

    private ResultActions list(User user, String query) throws Exception {
        return perform(get("/api/v1/job-posts?" + query), user);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, User user) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(user.getId())));
    }

    private long team(User user, String name) throws Exception {
        return data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"" + name + "\"}"), user)).get("teamId").asLong();
    }

    // 목록에서 이 테스트 사용자 팀의 공고만 (순서 그대로)
    private List<Long> ourIds(User user, String query) throws Exception {
        List<Long> ours = jdbcTemplate.queryForList("SELECT job_post_id FROM job_posts WHERE team_id IN "
                + "(SELECT team_id FROM team_members WHERE user_id IN "
                + "(SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'))", Long.class);
        List<Long> ids = new ArrayList<>();
        data(list(user, query + "&size=50")).get("items")
                .forEach(item -> ids.add(item.get("postId").asLong()));
        return ids.stream().filter(ours::contains).toList();
    }

    private JsonNode item(User user, String query, long postId) throws Exception {
        for (JsonNode item : data(list(user, query + "&size=50")).get("items")) {
            if (item.get("postId").asLong() == postId) {
                return item;
            }
        }
        throw new AssertionError("목록에 공고가 없음: " + postId);
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private static LocalDate today() {
        return LocalDate.now(KstTime.ZONE);
    }
}
