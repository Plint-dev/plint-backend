package com.plint.domain.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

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
 * 이슈 결정 (ISS-10) · 홈의 결정할 이슈 · 나에게 온 의견 요청 (TEAM-20).
 * 팀: 대표(관리자 기획자) · 관리자 개발자 · QA 멤버 · 디자인 멤버
 */
@SpringBootTest
@AutoConfigureMockMvc
class DecisionApiTest {

    private static final String DOMAIN = "@decision.test.plint";
    private static final String R1_TEXT = "가입 시 SMS 2단계 인증을 필수로 한다.";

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
    private long versionId;
    private long r1;
    private long issueId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(mockMvc.perform(post("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"))).get("teamId").asLong();
        JsonNode created = data(mockMvc.perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .param("name", "반찬앱")
                .param("text", "1. 회원\n가입 정책")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))));
        projectId = created.get("projectId").asLong();
        versionId = created.get("versionId").asLong();
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY' WHERE document_version_id = ?", versionId);
        developer = member("dev", "정개발", "BACKEND", true);
        qa = member("qa", "오큐에이", "QA", false);
        designer = member("design", "오지수", "DESIGN", false);

        r1 = requirement(1, R1_TEXT);
        issueId = issue(1, "가입 30초 ↔ 2단계 인증", qa, today().plusDays(5));
        link(issueId, r1);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String issues = "SELECT issue_id FROM issues WHERE project_id IN (" + projects + ")";
            jdbcTemplate.update("DELETE FROM notifications WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM decisions WHERE issue_id IN (" + issues + ")");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN "
                    + "(SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + "))");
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

    // ---- ISS-10 이슈 결정

    @Test
    void 기획자가_수정안과_함께_승인하면_결정과_수정안을_저장하고_의견_낸_사람과_올린_사람에게_알린다() throws Exception {
        long requestId = opinionRequest(issueId);
        opinion(requestId, designer, "결제 때만 인증해도 될 것 같아요");
        opinion(requestId, developer, null);   // 요청만 받고 안 씀
        long optionId = option(issueId);

        decide(owner, """
                {"result": "APPROVED", "reason": "가입 이탈을 줄이는 것이 1차 목표라서", "optionId": %d,
                 "changes": [{"requirementId": %d, "afterText": " 2단계 인증은 결제할 때만 요구한다. "}]}
                """.formatted(optionId, r1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisionId").isNumber())
                .andExpect(jsonPath("$.data.issueStatus").value("APPROVED"))
                .andExpect(jsonPath("$.data.appliedVersion").doesNotExist())
                .andExpect(jsonPath("$.data.reverifyJobId").doesNotExist())
                .andExpect(jsonPath("$.data.taskUpdateBatchId").doesNotExist());

        assertThat(issueStatus(issueId)).isEqualTo("APPROVED");
        Map<String, Object> decision = jdbcTemplate.queryForMap(
                "SELECT decision_id, result, reason, issue_option_id, decided_by FROM decisions WHERE issue_id = ?", issueId);
        assertThat(decision).containsEntry("result", "APPROVED")
                .containsEntry("reason", "가입 이탈을 줄이는 것이 1차 목표라서")
                .containsEntry("issue_option_id", optionId)
                .containsEntry("decided_by", owner.getId());
        assertThat(jdbcTemplate.queryForMap("SELECT requirement_id, before_text, after_text FROM decision_changes WHERE decision_id = ?",
                decision.get("decision_id")))
                .containsEntry("requirement_id", r1)
                .containsEntry("before_text", R1_TEXT)
                .containsEntry("after_text", "2단계 인증은 결제할 때만 요구한다.");

        // 의견을 낸 디자이너 · 올린 QA에게만 (안 쓴 개발자 · 결정한 본인은 빼고)
        assertThat(notified(qa)).containsExactly("2단계 인증은 결제할 때만 요구한다.");
        assertThat(notified(designer)).containsExactly("2단계 인증은 결제할 때만 요구한다.");
        assertThat(notified(developer)).isEmpty();
        assertThat(notified(owner)).isEmpty();

        // 상세에 결정이 보이고, 결정 뒤에는 다시 결정 · 의견 쓰기 못 함
        mockMvc.perform(get("/api/v1/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, bearer(qa)))
                .andExpect(jsonPath("$.data.decision.result").value("APPROVED"))
                .andExpect(jsonPath("$.data.decision.decidedBy").value("한서윤"))
                .andExpect(jsonPath("$.data.permissions.canDecide").value(false));
        decide(owner, "{\"result\": \"REJECTED\", \"reason\": \"다시\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_ALREADY_DECIDED"));
    }

    @Test
    void 요구사항이_걸린_이슈는_관리자_기획자만_안_걸린_이슈는_관리자_누구나_결정한다() throws Exception {
        decide(developer, "{\"result\": \"REJECTED\", \"reason\": \"이유\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ISSUE_403_CANNOT_DECIDE"))
                .andExpect(jsonPath("$.message").value("요구사항이 걸린 이슈는 관리자 기획자만 결정할 수 있습니다."));
        decide(qa, "{\"result\": \"REJECTED\", \"reason\": \"이유\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ISSUE_403_CANNOT_DECIDE"));
        decide(user("outsider", "외부인"), "{\"result\": \"REJECTED\", \"reason\": \"이유\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_403_NOT_MEMBER"));
        assertThat(issueStatus(issueId)).isEqualTo("DISCUSSION");

        long plain = issue(2, "알림 문구 정하기", owner, null);
        decide(plain, developer, "{\"result\": \"REJECTED\", \"reason\": \"지금 문구로 충분해서\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueStatus").value("REJECTED"));
        // 요구사항이 없는 이슈는 수정안 없이 승인
        long plain2 = issue(3, "온보딩 문구", owner, null);
        decide(plain2, developer, "{\"result\": \"APPROVED\", \"reason\": \"좋아요\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueStatus").value("APPROVED"));
        // 결정한 사람이 올린 사람이면 알리지 않음, 올린 사람이 다르면 알림
        assertThat(notified(developer)).isEmpty();
        assertThat(notified(owner)).containsExactly("알림 문구 정하기 이슈를 반려했어요", "온보딩 문구 이슈를 승인했어요");
    }

    @Test
    void 보류한_이슈는_다시_결정할_수_있고_결정을_덮어쓴다() throws Exception {
        decide(owner, "{\"result\": \"HELD\", \"reason\": \"개발 일정 확인 후\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueStatus").value("HELD"));
        assertThat(issueStatus(issueId)).isEqualTo("HELD");
        long decisionId = jdbcTemplate.queryForObject("SELECT decision_id FROM decisions WHERE issue_id = ?", Long.class, issueId);

        decide(owner, """
                {"result": "APPROVED", "reason": "일정 확인함",
                 "changes": [{"requirementId": %d, "afterText": "2단계 인증은 결제할 때만 요구한다."}]}
                """.formatted(r1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisionId").value(decisionId))
                .andExpect(jsonPath("$.data.issueStatus").value("APPROVED"));
        assertThat(jdbcTemplate.queryForMap("SELECT result, reason FROM decisions WHERE issue_id = ?", issueId))
                .containsEntry("result", "APPROVED").containsEntry("reason", "일정 확인함");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM decision_changes WHERE decision_id = ?",
                Integer.class, decisionId)).isEqualTo(1);
    }

    @Test
    void 결정_입력_검사() throws Exception {
        decide(owner, "{\"result\": \"APPROVED\", \"reason\": \"  \"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("결정 사유를 입력해 주세요."));
        decide(owner, "{\"result\": \"DONE\", \"reason\": \"이유\"}").andExpect(status().isBadRequest());
        decide(owner, "{\"reason\": \"이유\"}").andExpect(status().isBadRequest());
        decide(owner, "{\"result\": \"APPROVED\", \"reason\": \"이유\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("수정안")));
        decide(owner, change("APPROVED", r1, "   ")).andExpect(status().isBadRequest());
        decide(owner, change("APPROVED", r1, R1_TEXT)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("R-01")));
        decide(owner, change("REJECTED", r1, "바꾼 문장")).andExpect(status().isBadRequest());
        long other = requirement(2, "다른 문장");
        decide(owner, change("APPROVED", other, "바꾼 문장")).andExpect(status().isBadRequest());
        decide(owner, """
                {"result": "APPROVED", "reason": "이유", "changes": [
                  {"requirementId": %d, "afterText": "하나"}, {"requirementId": %d, "afterText": "둘"}]}
                """.formatted(r1, r1)).andExpect(status().isBadRequest());
        long otherOption = option(issue(2, "다른 이슈", owner, null));
        decide(owner, "{\"result\": \"REJECTED\", \"reason\": \"이유\", \"optionId\": " + otherOption + "}")
                .andExpect(status().isBadRequest());

        // 걸린 요구사항이 기획서에서 지워졌으면 승인 못 함 (반려 · 보류는 됨)
        jdbcTemplate.update("UPDATE requirements SET deleted_in_version_id = ? WHERE requirement_id = ?", versionId, r1);
        decide(owner, change("APPROVED", r1, "바꾼 문장")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("R-01 요구사항이 삭제")));
        assertThat(issueStatus(issueId)).isEqualTo("DISCUSSION");
        decide(owner, "{\"result\": \"HELD\", \"reason\": \"요구사항 검토 먼저\"}").andExpect(status().isOk());

        decide(-1L, owner, "{\"result\": \"HELD\", \"reason\": \"이유\"}").andExpect(status().isNotFound());
    }

    // ---- TEAM-20 홈: 결정할 이슈 · 나에게 온 의견 요청

    @Test
    void 관리자_홈에_결정할_이슈를_기한이_가까운_순으로_3개까지_보여준다() throws Exception {
        long due = issue(2, "오늘 마감", owner, today());
        issue(3, "기한 없음", owner, null);
        issue(4, "다음 주", owner, today().plusDays(7));
        long decided = issue(5, "이미 결정", owner, today().minusDays(1));
        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", decided);
        long requestId = opinionRequest(issueId);
        opinion(requestId, designer, "의견");
        opinion(requestId, developer, null);
        option(issueId);

        home(owner)
                .andExpect(jsonPath("$.data.headline.kind").value("DEADLINE_TODAY"))
                .andExpect(jsonPath("$.data.headline.count").value(1))
                .andExpect(jsonPath("$.data.issuesToDecide[*].label", contains("I-02", "I-01", "I-04")))
                .andExpect(jsonPath("$.data.issuesToDecide[0].issueId").value(due))
                .andExpect(jsonPath("$.data.issuesToDecide[1].title").value("가입 30초 ↔ 2단계 인증"))
                .andExpect(jsonPath("$.data.issuesToDecide[1].options").value(1))
                .andExpect(jsonPath("$.data.issuesToDecide[1].answeredOpinions").value(1))
                .andExpect(jsonPath("$.data.issuesToDecide[1].requestedOpinions").value(2))
                .andExpect(jsonPath("$.data.issuesToDecide[1].blockedTasks").value(0));

        // 오늘 마감이 없으면 새 의견(안 읽은 의견 답 알림) → 결정할 이슈 수
        jdbcTemplate.update("UPDATE issues SET deadline = NULL WHERE issue_id = ?", due);
        jdbcTemplate.update("""
                INSERT INTO notifications (user_id, team_id, type, payload, created_at)
                VALUES (?, ?, 'OPINION_ANSWERED', CAST(? AS jsonb), now())
                """, owner.getId(), teamId, "{\"projectId\": " + projectId + "}");
        home(owner).andExpect(jsonPath("$.data.headline.kind").value("NEW_OPINIONS"))
                .andExpect(jsonPath("$.data.headline.count").value(1));
        jdbcTemplate.update("UPDATE notifications SET read_at = now() WHERE user_id = ?", owner.getId());
        home(owner).andExpect(jsonPath("$.data.headline.kind").value("UNDECIDED"))
                .andExpect(jsonPath("$.data.headline.count").value(4));

        home(qa).andExpect(jsonPath("$.data.issuesToDecide").doesNotExist());
    }

    @Test
    void 홈에_결정_전_이슈의_나에게_온_의견_요청을_안_쓴_것부터_보여준다() throws Exception {
        long second = issue(2, "취소 정책", owner, null);
        long answeredRequest = opinionRequest(second);
        opinion(answeredRequest, qa, "답함");
        long pendingRequest = opinionRequest(issueId);
        opinion(pendingRequest, qa, null);
        long decided = issue(3, "결정된 이슈", owner, null);
        opinion(opinionRequest(decided), qa, null);
        jdbcTemplate.update("UPDATE issues SET status = 'REJECTED' WHERE issue_id = ?", decided);

        home(qa)
                .andExpect(jsonPath("$.data.headline.kind").value("OPINION_REQUESTED"))
                .andExpect(jsonPath("$.data.headline.count").value(1))
                .andExpect(jsonPath("$.data.myOpinionRequests[*].label", contains("I-01", "I-02")))
                .andExpect(jsonPath("$.data.myOpinionRequests[0].requester").value("한서윤"))
                .andExpect(jsonPath("$.data.myOpinionRequests[0].deadline").value(today().plusDays(2).toString()))
                .andExpect(jsonPath("$.data.myOpinionRequests[0].answered").value(false))
                .andExpect(jsonPath("$.data.myOpinionRequests[1].answered").value(true));

        // 결정되면 목록에서 빠지고, 결정 완료 알림이 오면 제목이 기획 변경으로
        decide(owner, change("APPROVED", r1, "2단계 인증은 결제할 때만 요구한다.")).andExpect(status().isOk());
        home(qa)
                .andExpect(jsonPath("$.data.headline.kind").value("PLAN_CHANGED"))
                .andExpect(jsonPath("$.data.myOpinionRequests[*].label", contains("I-02")))
                .andExpect(jsonPath("$.data.changeNotice.label").value("I-01"))
                .andExpect(jsonPath("$.data.changeNotice.text").value("2단계 인증은 결제할 때만 요구한다."));
    }

    private ResultActions decide(User user, String body) throws Exception {
        return decide(issueId, user, body);
    }

    private ResultActions decide(long issueId, User user, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/issues/" + issueId + "/decision")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String change(String result, long requirementId, String afterText) {
        return """
                {"result": "%s", "reason": "이유", "changes": [{"requirementId": %d, "afterText": "%s"}]}
                """.formatted(result, requirementId, afterText);
    }

    private ResultActions home(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/" + projectId + "/home").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private long requirement(int reqNo, String text) {
        long id = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority_confirmed, created_via, created_at)
                VALUES (?, ?, '{POLICY}', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId, reqNo);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset, end_offset, created_at)
                VALUES (?, ?, '1. 회원', ?, 0, ?, now())
                """, id, versionId, text, text.length());
        return id;
    }

    private long issue(int issueNo, String title, User requester, LocalDate deadline) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, requester_id, deadline,
                                    created_at, updated_at)
                VALUES (?, ?, ?, 'MANUAL', 'POLICY', 'DISCUSSION', ?, ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, issueNo, title, requester.getId(), deadline);
    }

    private void link(long issueId, long requirementId) {
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", issueId, requirementId);
    }

    private long option(long issueId) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issue_options (issue_id, order_no, title, pros, cons)
                VALUES (?, 1, '2단계 인증은 결제할 때만', '{가입이 빨라져요}', '{도용 위험이 남아요}') RETURNING issue_option_id
                """, Long.class, issueId);
    }

    private long opinionRequest(long issueId) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO opinion_requests (issue_id, requested_by, content, deadline, created_at)
                VALUES (?, ?, '어떻게 생각하세요?', ?, now()) RETURNING opinion_request_id
                """, Long.class, issueId, owner.getId(), today().plusDays(2));
    }

    // body가 null이면 요청만 받고 아직 안 쓴 의견
    private void opinion(long requestId, User by, String body) {
        jdbcTemplate.update("""
                INSERT INTO opinions (opinion_request_id, user_id, body, answered_at)
                VALUES (?, ?, ?, CASE WHEN CAST(? AS text) IS NULL THEN NULL ELSE now() END)
                """, requestId, by.getId(), body, body);
    }

    private String issueStatus(long issueId) {
        return jdbcTemplate.queryForObject("SELECT status FROM issues WHERE issue_id = ?", String.class, issueId);
    }

    // 받은 결정 완료 알림의 안내 문장 (받은 순)
    private List<String> notified(User user) {
        return jdbcTemplate.queryForList("""
                SELECT payload ->> 'text' FROM notifications WHERE user_id = ? AND type = 'DECISION_DONE'
                ORDER BY notification_id
                """, String.class, user.getId());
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
