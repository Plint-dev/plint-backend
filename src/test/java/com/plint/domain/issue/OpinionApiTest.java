package com.plint.domain.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.util.KstTime;

/**
 * 의견 요청 대상 추천 (ISS-06) · 의견 요청 보내기 (ISS-07) · 나에게 온 요청 (ISS-08) · 의견 보내기 (ISS-09) · 의견 수정 (ISS-11).
 * 팀: 대표(관리자 기획자) · 관리자 개발자 · QA 멤버 · 디자인 멤버
 */
@SpringBootTest
@AutoConfigureMockMvc
class OpinionApiTest {

    private static final String DOMAIN = "@opinion.test.plint";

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
    private User developer;
    private User qa;
    private User designer;
    private long teamId;
    private long projectId;
    private long issueId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(mockMvc.perform(post("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"))).get("teamId").asLong();
        projectId = data(mockMvc.perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .param("name", "반찬앱")
                .param("text", "1. 주문\n주문 취소 정책")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)))).get("projectId").asLong();
        developer = member("dev", "정개발", "BACKEND", true);
        qa = member("qa", "오큐에이", "QA", false);
        designer = member("design", "오지수", "DESIGN", false);
        issueId = issue(today().plusDays(10));
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM notifications WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    // ---- ISS-06 의견 요청 대상 추천

    @Test
    void 이슈_타입과_같은_분야의_멤버를_추천하고_본인은_뺀다() throws Exception {
        fields(qa, "{POLICY,TECH}");
        fields(designer, "{UX}");

        candidates(owner, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recommended[*].name", contains("오큐에이")))
                .andExpect(jsonPath("$.data.recommended[0].jobs", contains("QA")))
                .andExpect(jsonPath("$.data.recommended[0].fields", contains("POLICY", "TECH")))
                .andExpect(jsonPath("$.data.members[*].name", contains("오지수", "정개발")));
    }

    @Test
    void 걸린_요구사항_분야가_있으면_타입보다_먼저_본다() throws Exception {
        fields(qa, "{POLICY}");
        fields(designer, "{UX}");
        long requirementId = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority_confirmed, created_via, created_at)
                VALUES (?, 1, '{UX}', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId);
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", issueId, requirementId);

        candidates(owner, "")
                .andExpect(jsonPath("$.data.recommended[*].name", contains("오지수")))
                .andExpect(jsonPath("$.data.members[*].name", contains("오큐에이", "정개발")));
    }

    @Test
    void 분야가_맞는_사람이_없으면_이슈_타입에_맞는_직무로_추천한다() throws Exception {
        jdbcTemplate.update("UPDATE issues SET issue_type = 'DEV' WHERE issue_id = ?", issueId);
        candidates(owner, "")
                .andExpect(jsonPath("$.data.recommended[*].name", contains("정개발")))
                .andExpect(jsonPath("$.data.members[*].name", contains("오지수", "오큐에이")));

        // 기획 타입인데 본인 말고 기획자가 없으면 추천은 빈 칸
        jdbcTemplate.update("UPDATE issues SET issue_type = 'PLANNING' WHERE issue_id = ?", issueId);
        candidates(owner, "")
                .andExpect(jsonPath("$.data.recommended.length()").value(0))
                .andExpect(jsonPath("$.data.members.length()").value(3));
    }

    @Test
    void 이미_답한_사람은_맨_아래로_보내고_요청_여부와_답_여부를_알려준다() throws Exception {
        request(owner, designer, developer).andExpect(status().isCreated());
        answer(designer, "{\"body\": \"괜찮아요\"}").andExpect(status().isOk());

        candidates(owner, "")
                .andExpect(jsonPath("$.data.members[*].name", contains("오큐에이", "정개발", "오지수")))
                .andExpect(jsonPath("$.data.members[1].alreadyRequested").value(true))
                .andExpect(jsonPath("$.data.members[1].answered").value(false))
                .andExpect(jsonPath("$.data.members[2].alreadyRequested").value(true))
                .andExpect(jsonPath("$.data.members[2].answered").value(true));
    }

    @Test
    void 이름으로_찾고_관리자만_결정_전에만_볼_수_있다() throws Exception {
        candidates(owner, "?q=오").andExpect(jsonPath("$.data.members[*].name", contains("오지수", "오큐에이")));
        candidates(owner, "?q=%25").andExpect(jsonPath("$.data.members.length()").value(0));

        candidates(qa, "").andExpect(status().isForbidden());
        // 다른 관리자가 보면 대표(기획자)가 정책 이슈 추천에 들어감
        candidates(developer, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recommended[*].name", contains("한서윤")))
                .andExpect(jsonPath("$.data.members[*].name", contains("오지수", "오큐에이")));

        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", issueId);
        candidates(owner, "").andExpect(status().isConflict());
    }

    // ---- ISS-07 의견 요청 보내기

    @Test
    void 받는_사람마다_빈_의견을_만들고_이슈를_의견_요청_중으로_바꾸고_알린다() throws Exception {
        JsonNode data = data(request(owner, qa, designer)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.issueStatus").value("REQUESTING"))
                .andExpect(jsonPath("$.data.opinionIds.length()").value(2)));

        long requestId = data.get("requestId").asLong();
        assertThat(jdbcTemplate.queryForMap("SELECT content, deadline, requested_by FROM opinion_requests WHERE opinion_request_id = ?",
                requestId)).containsEntry("content", "SMS 인증을 넣으면 가입 시간이 얼마나 늘까요?")
                .containsEntry("requested_by", owner.getId());
        assertThat(jdbcTemplate.queryForList("SELECT user_id FROM opinions WHERE opinion_request_id = ? AND body IS NULL ORDER BY user_id",
                Long.class, requestId)).containsExactly(qa.getId(), designer.getId());
        assertThat(issueStatus()).isEqualTo("REQUESTING");
        assertThat(notifications(qa)).containsExactly("OPINION_REQUESTED");
        assertThat(notifications(designer)).containsExactly("OPINION_REQUESTED");

        // 상세에도 요청한 수로 보임
        detail(owner).andExpect(jsonPath("$.data.opinions.requested").value(2))
                .andExpect(jsonPath("$.data.opinions.answered").value(0));
    }

    @Test
    void 의견_요청_입력_검사() throws Exception {
        sendRequest(owner, "{\"userIds\": [], \"content\": \"물어봄\"}").andExpect(status().isBadRequest());
        sendRequest(owner, "{\"userIds\": [" + qa.getId() + ", null], \"content\": \"물어봄\"}").andExpect(status().isBadRequest());
        sendRequest(owner, "{\"userIds\": [" + owner.getId() + "], \"content\": \"물어봄\"}").andExpect(status().isBadRequest());
        sendRequest(owner, "{\"userIds\": [" + user("outsider", "외부인").getId() + "], \"content\": \"물어봄\"}")
                .andExpect(status().isBadRequest());
        jdbcTemplate.update("UPDATE team_members SET status = 'REMOVED' WHERE team_id = ? AND user_id = ?", teamId, designer.getId());
        sendRequest(owner, "{\"userIds\": [" + designer.getId() + "], \"content\": \"물어봄\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("선택한 팀원이 더 이상 프로젝트에 참여하지 않습니다."));
        sendRequest(owner, "{\"userIds\": [" + qa.getId() + "], \"content\": \"  \"}").andExpect(status().isBadRequest());
        sendRequest(owner, "{\"userIds\": [" + qa.getId() + "], \"content\": \"물어봄\", \"deadline\": \"" + today().minusDays(1) + "\"}")
                .andExpect(status().isBadRequest());
        // 이슈 결정 기한(10일 뒤)보다 늦게는 안 됨
        sendRequest(owner, "{\"userIds\": [" + qa.getId() + "], \"content\": \"물어봄\", \"deadline\": \"" + today().plusDays(11) + "\"}")
                .andExpect(status().isBadRequest());
        assertThat(issueStatus()).isEqualTo("DISCUSSION");
    }

    @Test
    void 의견_요청은_관리자만_결정_전_이슈에만() throws Exception {
        request(qa, designer).andExpect(status().isForbidden());
        request(developer, qa).andExpect(status().isCreated());

        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", issueId);
        request(owner, qa)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_ALREADY_DECIDED"));
        mockMvc.perform(post("/api/v1/issues/999999999/opinion-requests")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\": [" + qa.getId() + "], \"content\": \"물어봄\"}"))
                .andExpect(status().isNotFound());
    }

    // ---- ISS-09 의견 보내기 · ISS-08 나에게 온 요청

    @Test
    void 요청받은_사람이_의견을_쓰면_요청한_관리자에게_알리고_목록에서_답한_것으로_보인다() throws Exception {
        request(owner, qa, designer);
        mine(qa, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].issueId").value(issueId))
                .andExpect(jsonPath("$.data[0].label").value("I-01"))
                .andExpect(jsonPath("$.data[0].title").value("취소 정책 정하기"))
                .andExpect(jsonPath("$.data[0].requester").value("한서윤"))
                .andExpect(jsonPath("$.data[0].content").value("SMS 인증을 넣으면 가입 시간이 얼마나 늘까요?"))
                .andExpect(jsonPath("$.data[0].deadline").value(today().plusDays(3).toString()))
                .andExpect(jsonPath("$.data[0].answered").value(false));

        long opinionId = data(answer(qa, "{\"body\": \"  SMS 입력만 15초 걸려요.  \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.answeredAt").isNotEmpty())).get("opinionId").asLong();

        assertThat(jdbcTemplate.queryForObject("SELECT body FROM opinions WHERE opinion_id = ?", String.class, opinionId))
                .isEqualTo("SMS 입력만 15초 걸려요.");
        assertThat(notifications(owner)).containsExactly("OPINION_ANSWERED");
        mine(qa, "&answered=false").andExpect(jsonPath("$.data.length()").value(0));
        mine(qa, "&answered=true").andExpect(jsonPath("$.data[*].opinionId", contains((int) opinionId)));
        detail(owner)
                .andExpect(jsonPath("$.data.opinions.answered").value(1))
                .andExpect(jsonPath("$.data.opinions.items[0].body").value("SMS 입력만 15초 걸려요."));
        detail(qa).andExpect(jsonPath("$.data.permissions.canWriteOpinion").value(false));
    }

    @Test
    void 의견은_요청받은_사람만_한_번만_쓰고_결정되면_못_쓴다() throws Exception {
        request(owner, qa);

        answer(developer, "{\"body\": \"제 생각은\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ISSUE_403_NOT_REQUESTED"));
        answer(qa, "{\"body\": \" \"}").andExpect(status().isBadRequest());
        answer(qa, "{\"body\": \"첫 의견\"}").andExpect(status().isOk());
        answer(qa, "{\"body\": \"또 씀\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_ALREADY_ANSWERED"));

        // 새로 요청받으면 다시 쓸 수 있음
        request(owner, qa);
        answer(qa, "{\"body\": \"두 번째 요청에 답함\"}").andExpect(status().isOk());

        request(owner, designer);
        jdbcTemplate.update("UPDATE issues SET status = 'REJECTED' WHERE issue_id = ?", issueId);
        answer(designer, "{\"body\": \"늦은 의견\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_ALREADY_DECIDED"));
        // 결정된 이슈의 요청은 목록에서 빠짐
        mine(designer, "").andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void 기한이_지나도_의견을_쓸_수_있다() throws Exception {
        request(owner, qa);
        jdbcTemplate.update("UPDATE opinion_requests SET deadline = ? WHERE issue_id = ?", today().minusDays(2), issueId);

        answer(qa, "{\"body\": \"늦었지만 의견\"}").andExpect(status().isOk());
    }

    @Test
    void 나에게_온_요청은_프로젝트를_꼭_보내야_한다() throws Exception {
        mockMvc.perform(get("/api/v1/me/opinion-requests?projectId=").header(HttpHeaders.AUTHORIZATION, bearer(qa)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/me/opinion-requests").header(HttpHeaders.AUTHORIZATION, bearer(qa)))
                .andExpect(status().isBadRequest());
        mine(user("outsider", "외부인"), "").andExpect(status().isForbidden());
    }

    // ---- ISS-11 의견 수정

    @Test
    void 내_의견만_결정_전까지_고친다() throws Exception {
        request(owner, qa, designer);
        long opinionId = data(answer(qa, "{\"body\": \"첫 의견\"}")).get("opinionId").asLong();
        long unanswered = jdbcTemplate.queryForObject("SELECT opinion_id FROM opinions WHERE user_id = ?", Long.class, designer.getId());

        edit(opinionId, qa, "{\"body\": \"고친 의견\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.opinionId").value(opinionId))
                .andExpect(jsonPath("$.data.answeredAt").isNotEmpty());
        assertThat(jdbcTemplate.queryForObject("SELECT body FROM opinions WHERE opinion_id = ?", String.class, opinionId))
                .isEqualTo("고친 의견");
        // 처음 답한 시각은 그대로 두고 고친 시각을 따로 남김 (다른 팀원에게 "수정됨"으로 보임)
        assertThat(jdbcTemplate.queryForObject(
                "SELECT edited_at IS NOT NULL AND answered_at <= edited_at FROM opinions WHERE opinion_id = ?",
                Boolean.class, opinionId)).isTrue();

        edit(opinionId, designer, "{\"body\": \"남의 의견\"}").andExpect(status().isForbidden());
        edit(opinionId, qa, "{\"body\": \"\"}").andExpect(status().isBadRequest());
        edit(unanswered, designer, "{\"body\": \"아직 안 보낸 의견\"}").andExpect(status().isBadRequest());
        edit(999999999L, qa, "{\"body\": \"없음\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OPINION_404_NOT_FOUND"));

        // 팀을 나가면 자기 의견도 못 고침
        jdbcTemplate.update("UPDATE team_members SET status = 'REMOVED' WHERE team_id = ? AND user_id = ?", teamId, qa.getId());
        edit(opinionId, qa, "{\"body\": \"나간 뒤\"}").andExpect(status().isForbidden());
        jdbcTemplate.update("UPDATE team_members SET status = 'ACTIVE' WHERE team_id = ? AND user_id = ?", teamId, qa.getId());

        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", issueId);
        edit(opinionId, qa, "{\"body\": \"결정 뒤\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_ALREADY_DECIDED"));
    }

    private long issue(LocalDate deadline) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, deadline, created_at, updated_at)
                VALUES (?, 1, '취소 정책 정하기', 'MANUAL', 'POLICY', 'DISCUSSION', ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, deadline);
    }

    private ResultActions candidates(User user, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/issues/" + issueId + "/opinion-candidates" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private void fields(User user, String fields) {
        jdbcTemplate.update("UPDATE team_members SET fields = CAST(? AS text[]) WHERE team_id = ? AND user_id = ?",
                fields, teamId, user.getId());
    }

    private ResultActions request(User by, User... to) throws Exception {
        String ids = String.join(", ", Arrays.stream(to).map(user -> user.getId().toString()).toList());
        return sendRequest(by, "{\"userIds\": [" + ids + "], \"content\": \"SMS 인증을 넣으면 가입 시간이 얼마나 늘까요?\", "
                + "\"deadline\": \"" + today().plusDays(3) + "\"}");
    }

    private ResultActions sendRequest(User by, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/issues/" + issueId + "/opinion-requests")
                .header(HttpHeaders.AUTHORIZATION, bearer(by))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions answer(User by, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/issues/" + issueId + "/opinions")
                .header(HttpHeaders.AUTHORIZATION, bearer(by))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions edit(long opinionId, User by, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/opinions/" + opinionId)
                .header(HttpHeaders.AUTHORIZATION, bearer(by))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    // 이 프로젝트의 나에게 온 요청 (extra는 "&answered=false"처럼 덧붙일 조건)
    private ResultActions mine(User user, String extra) throws Exception {
        return mockMvc.perform(get("/api/v1/me/opinion-requests?projectId=" + projectId + extra)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions detail(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private String issueStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM issues WHERE issue_id = ?", String.class, issueId);
    }

    private List<String> notifications(User user) {
        return jdbcTemplate.queryForList("SELECT type FROM notifications WHERE user_id = ? AND team_id = ?",
                String.class, user.getId(), teamId);
    }

    private static LocalDate today() {
        return LocalDate.now(KstTime.ZONE);
    }

    private User member(String localPart, String name, String job, boolean admin) {
        User user = user(localPart, name);
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, ?, false, 'ACTIVE', now(), now()) RETURNING team_member_id
                """, Long.class, teamId, user.getId(), admin);
        jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, ?)", memberId, job);
        return user;
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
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
