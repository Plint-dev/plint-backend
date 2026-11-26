package com.plint.domain.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/**
 * 요구사항 표 (REQ-01) · 상세 (REQ-02).
 * v1 → v1.1에서 R-01은 문장이 바뀌고, R-02는 그대로, R-03은 빠지고, R-04는 새로 생김
 */
@SpringBootTest
@AutoConfigureMockMvc
class RequirementApiTest {

    private static final String DOMAIN = "@requirement.test.plint";
    // 버전마다 문장 기록이 저장된 시각 (v1.1을 분석할 때 안 바뀐 문장도 새 기록이 생김)
    private static final String V1_AT = "2026-10-01 10:00:00+09";
    private static final String V11_AT = "2026-10-20 10:00:00+09";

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
    private long teamId;
    private long projectId;
    private long r1;
    private long r2;
    private long r3;
    private long openIssueId;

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
                .param("text", "1. 주문\n주문 취소 정책")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))));
        projectId = created.get("projectId").asLong();
        long v1 = created.get("versionId").asLong();
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY' WHERE document_version_id = ?", v1);
        long v11 = jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, 1, 1, 'UPLOAD', '{"type": "doc", "content": []}', 'READY', ?, now()) RETURNING document_version_id
                """, Long.class, projectId, owner.getId());

        r1 = requirement(1, "{POLICY}", "MUST", false);
        r2 = requirement(2, "{UX}", "SHOULD", true);
        r3 = requirement(3, "{TECH}", "COULD", false);
        long r4 = requirement(4, "{POLICY,TECH}", "MUST", false);
        revision(r1, v1, "주문 취소는 픽업 2시간 전까지 할 수 있다.", "2. 주문", 10, V1_AT);
        revision(r2, v1, "취소 기한이 지나면 취소 버튼을 숨긴다.", "2. 주문", 30, V1_AT);
        revision(r3, v1, "주문이 접수되면 푸시 알림을 보낸다.", "3. 알림", 50, V1_AT);
        revision(r1, v11, "주문 취소는 픽업 3시간 전까지 할 수 있다.", "2. 주문", 10, V11_AT);
        revision(r2, v11, "취소 기한이 지나면 취소 버튼을 숨긴다.", "2. 주문", 30, V11_AT);
        revision(r4, v11, "카카오페이 간편결제를 지원한다.", "4. 결제", 70, V11_AT);

        // 미결 이슈 I-01 (R-02), R-01 문장을 바꾼 승인 결정 I-02
        openIssueId = issue(1, "DISCUSSION", r2);
        long approved = issue(2, "APPLIED", r1);
        long decisionId = jdbcTemplate.queryForObject("""
                INSERT INTO decisions (issue_id, result, reason, decided_by, applied_version_id, decided_at)
                VALUES (?, 'APPROVED', '픽업 준비 시간이 부족해서', ?, ?, '2026-10-15 14:00:00+09') RETURNING decision_id
                """, Long.class, approved, owner.getId(), v11);
        jdbcTemplate.update("""
                INSERT INTO decision_changes (decision_id, requirement_id, before_text, after_text) VALUES (?, ?, ?, ?)
                """, decisionId, r1, "주문 취소는 픽업 2시간 전까지 할 수 있다.", "주문 취소는 픽업 3시간 전까지 할 수 있다.");
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String issues = "SELECT issue_id FROM issues WHERE project_id IN (" + projects + ")";
            String requirements = "SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + ")";
            jdbcTemplate.update("DELETE FROM decisions WHERE issue_id IN (" + issues + ")");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN (" + requirements + ")");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
            String versions = "SELECT document_version_id FROM document_versions WHERE project_id IN (" + projects + ")";
            jdbcTemplate.update("DELETE FROM document_sentences WHERE document_version_id IN (" + versions + ")");
            jdbcTemplate.update("DELETE FROM document_chunks WHERE document_version_id IN (" + versions + ")");
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    // ---- REQ-01

    @Test
    void 최신_버전_요구사항을_문서_순서로_돌려주고_빠진_요구사항은_숨긴다() throws Exception {
        list("")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[0].requirementId").value(r1))
                .andExpect(jsonPath("$.data.items[0].label").value("R-01"))
                .andExpect(jsonPath("$.data.items[0].text").value("주문 취소는 픽업 3시간 전까지 할 수 있다."))
                .andExpect(jsonPath("$.data.items[0].fields[0]").value("POLICY"))
                .andExpect(jsonPath("$.data.items[0].priority").value("MUST"))
                .andExpect(jsonPath("$.data.items[0].priorityConfirmed").value(false))
                // 반영 완료된 이슈는 세지 않음
                .andExpect(jsonPath("$.data.items[0].issueCount").value(0))
                .andExpect(jsonPath("$.data.items[0].deleted").value(false))
                .andExpect(jsonPath("$.data.items[1].label").value("R-02"))
                .andExpect(jsonPath("$.data.items[1].priorityConfirmed").value(true))
                .andExpect(jsonPath("$.data.items[1].issueCount").value(1))
                .andExpect(jsonPath("$.data.items[2].label").value("R-04"))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(10))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(1))
                .andExpect(jsonPath("$.data.emptyReason").doesNotExist());
    }

    @Test
    void 바로_앞_버전과_비교해_바뀐_것_새로_생긴_것_빠진_것을_거른다() throws Exception {
        list("?change=MODIFIED").andExpect(jsonPath("$.data.items[*].label", contains("R-01")));
        list("?change=ADDED").andExpect(jsonPath("$.data.items[*].label", contains("R-04")));
        list("?change=DELETED")
                .andExpect(jsonPath("$.data.items[*].label", contains("R-03")))
                .andExpect(jsonPath("$.data.items[0].deleted").value(true))
                .andExpect(jsonPath("$.data.items[0].text").value("주문이 접수되면 푸시 알림을 보낸다."));
        list("?change=MODIFIED&change=ADDED").andExpect(jsonPath("$.data.items[*].label", contains("R-01", "R-04")));
    }

    @Test
    void 문장과_R_번호로_찾고_띄어쓰기는_모두_들어간_것만() throws Exception {
        list("?q=3시간").andExpect(jsonPath("$.data.items[*].label", contains("R-01")));
        list("?q=R-02").andExpect(jsonPath("$.data.items[*].label", contains("R-02")));
        list("?q=r4").andExpect(jsonPath("$.data.items[*].label", contains("R-04")));
        list("?q=취소 버튼").andExpect(jsonPath("$.data.items[*].label", contains("R-02")));
        // 아주 긴 번호도 오류 없이 결과 없음
        list("?q=r99999999999").andExpect(status().isOk()).andExpect(jsonPath("$.data.emptyReason").value("SEARCH"));
        list("?q=취소 결제")
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.emptyReason").value("SEARCH"));
    }

    @Test
    void 분야_섹션_우선순위로_거르고_없으면_필터_때문이라고_알린다() throws Exception {
        list("?field=TECH").andExpect(jsonPath("$.data.items[*].label", contains("R-04")));
        list("?section=2. 주문").andExpect(jsonPath("$.data.items[*].label", contains("R-01", "R-02")));
        list("?priority=MUST").andExpect(jsonPath("$.data.items[*].label", contains("R-01", "R-04")));
        list("?priority=SHOULD&priority=COULD").andExpect(jsonPath("$.data.items[*].label", contains("R-02")));
        list("?section=9. 없음")
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.emptyReason").value("FILTER"));
    }

    @Test
    void 최근_변경순은_지금_문장이_처음_나타난_때를_기준으로() throws Exception {
        // R-01은 v1.1에서 바뀌고 R-04는 v1.1에서 생김, R-02는 v1부터 그대로라 맨 뒤
        list("?sort=recentChange").andExpect(jsonPath("$.data.items[*].label", contains("R-01", "R-04", "R-02")));
    }

    @Test
    void 정렬과_페이지() throws Exception {
        list("?sort=issueCount").andExpect(jsonPath("$.data.items[0].label").value("R-02"));
        list("?size=2&page=2")
                .andExpect(jsonPath("$.data.items[*].label", contains("R-04")))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2));
        list("?size=2&page=5").andExpect(jsonPath("$.data.items.length()").value(0));
        // 아주 큰 page도 오류 없이 빈 목록
        list("?size=100&page=2147483647").andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0));
    }

    @Test
    void 미결_이슈_유무와_우선순위_확정_여부로_거른다() throws Exception {
        list("?issue=WITH").andExpect(jsonPath("$.data.items[*].label", contains("R-02")));
        list("?issue=WITHOUT").andExpect(jsonPath("$.data.items[*].label", contains("R-01", "R-04")));
        list("?confirmed=false").andExpect(jsonPath("$.data.items[*].label", contains("R-01", "R-04")));
        list("?confirmed=true").andExpect(jsonPath("$.data.items[*].label", contains("R-02")));
        list("?issue=WITH&confirmed=false")
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.emptyReason").value("FILTER"));
    }

    @Test
    void 잘못된_값은_400() throws Exception {
        list("?issue=MAYBE").andExpect(status().isBadRequest());
        list("?field=DESIGN").andExpect(status().isBadRequest());
        list("?priority=HIGH").andExpect(status().isBadRequest());
        list("?change=REMOVED").andExpect(status().isBadRequest());
        list("?sort=name").andExpect(status().isBadRequest());
        list("?size=0").andExpect(status().isBadRequest());
        list("?page=0").andExpect(status().isBadRequest());
    }

    @Test
    void 요구사항은_기획_직무만_본다() throws Exception {
        User developer = member("dev", "BACKEND");
        mockMvc.perform(get("/api/v1/projects/" + projectId + "/requirements")
                        .header(HttpHeaders.AUTHORIZATION, bearer(developer)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/requirements/" + r1).header(HttpHeaders.AUTHORIZATION, bearer(developer)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/requirements/" + r1).header(HttpHeaders.AUTHORIZATION, bearer(user("outsider", "외부인"))))
                .andExpect(status().isForbidden());
    }

    // ---- REQ-02

    @Test
    void 상세는_지금_문장_직전_문장_바꾼_결정을_돌려준다() throws Exception {
        detail(r1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.label").value("R-01"))
                .andExpect(jsonPath("$.data.text").value("주문 취소는 픽업 3시간 전까지 할 수 있다."))
                .andExpect(jsonPath("$.data.previous.version").value("v1"))
                .andExpect(jsonPath("$.data.previous.text").value("주문 취소는 픽업 2시간 전까지 할 수 있다."))
                .andExpect(jsonPath("$.data.decision.label").value("I-02"))
                .andExpect(jsonPath("$.data.decision.decidedAt").value("2026-10-15"))
                .andExpect(jsonPath("$.data.decision.reason").value("픽업 준비 시간이 부족해서"))
                .andExpect(jsonPath("$.data.section").value("2. 주문"))
                .andExpect(jsonPath("$.data.fields[0]").value("POLICY"))
                .andExpect(jsonPath("$.data.priority").value("MUST"))
                .andExpect(jsonPath("$.data.priorityConfirmed").value(false))
                .andExpect(jsonPath("$.data.deleted").value(false))
                .andExpect(jsonPath("$.data.openIssueIds.length()").value(0))
                .andExpect(jsonPath("$.data.change").value("MODIFIED"))
                .andExpect(jsonPath("$.data.changedIn").value("v1.1"));
    }

    @Test
    void 상세는_가장_최근_변경_종류와_버전을_돌려준다() throws Exception {
        long r4 = jdbcTemplate.queryForObject(
                "SELECT requirement_id FROM requirements WHERE project_id = ? AND req_no = 4", Long.class, projectId);
        detail(r4).andExpect(jsonPath("$.data.change").value("ADDED")).andExpect(jsonPath("$.data.changedIn").value("v1.1"));
        detail(r3).andExpect(jsonPath("$.data.change").value("DELETED")).andExpect(jsonPath("$.data.changedIn").value("v1.1"));
        detail(r2).andExpect(jsonPath("$.data.change").doesNotExist()).andExpect(jsonPath("$.data.changedIn").doesNotExist());
    }

    @Test
    void 상세는_섹션_안_문단과_문장_위치를_돌려준다() throws Exception {
        long v11 = jdbcTemplate.queryForObject(
                "SELECT document_version_id FROM document_versions WHERE project_id = ? AND minor = 1", Long.class, projectId);
        // "2. 주문"(0~5) / "배송 안내."(6~12) / "취소 규칙을 둔다. 취소 기한이 지나면 취소 버튼을 숨긴다."(13~)
        jdbcTemplate.update("""
                UPDATE document_versions SET content = CAST(? AS jsonb) WHERE document_version_id = ?
                """, """
                {"type": "doc", "content": [
                  {"type": "heading", "attrs": {"level": 1}, "content": [{"type": "text", "text": "2. 주문"}]},
                  {"type": "paragraph", "content": [{"type": "text", "text": "배송 안내."}]},
                  {"type": "paragraph", "content": [{"type": "text", "text": "취소 규칙을 둔다. 취소 기한이 지나면 취소 버튼을 숨긴다."}]}
                ]}
                """, v11);
        long chunkId = jdbcTemplate.queryForObject("""
                INSERT INTO document_chunks (document_version_id, seq, section_path, text, start_offset, end_offset, created_at)
                VALUES (?, 1, '2. 주문', '', 0, 45, now()) RETURNING document_chunk_id
                """, Long.class, v11);
        int[][] sentences = {{6, 12}, {13, 23}, {24, 45}};
        for (int i = 0; i < sentences.length; i++) {
            jdbcTemplate.update("""
                    INSERT INTO document_sentences (document_version_id, document_chunk_id, seq, text, start_offset, end_offset, created_at)
                    VALUES (?, ?, ?, '', ?, ?, now())
                    """, v11, chunkId, i + 1, sentences[i][0], sentences[i][1]);
        }
        jdbcTemplate.update("UPDATE requirement_revisions SET start_offset = 24 WHERE requirement_id = ? AND document_version_id = ?",
                r2, v11);

        detail(r2)
                .andExpect(jsonPath("$.data.position.paragraph").value(2))
                .andExpect(jsonPath("$.data.position.sentence").value(2))
                .andExpect(jsonPath("$.data.start").value(24))
                .andExpect(jsonPath("$.data.end").exists());
        detail(r1)
                .andExpect(jsonPath("$.data.position.paragraph").value(1))
                .andExpect(jsonPath("$.data.position.sentence").value(1));
        // 원문 길이를 넘는 위치(R-04, 70)는 못 찾아 null
        long r4 = jdbcTemplate.queryForObject(
                "SELECT requirement_id FROM requirements WHERE project_id = ? AND req_no = 4", Long.class, projectId);
        detail(r4).andExpect(jsonPath("$.data.position").doesNotExist());
    }

    @Test
    void 바뀐_적_없으면_직전_문장이_없고_미결_이슈를_돌려준다() throws Exception {
        detail(r2)
                .andExpect(jsonPath("$.data.previous").doesNotExist())
                .andExpect(jsonPath("$.data.decision").doesNotExist())
                .andExpect(jsonPath("$.data.openIssueIds[0]").value(openIssueId));
    }

    @Test
    void 빠진_요구사항은_마지막_문장과_삭제_표시_없는_요구사항은_404() throws Exception {
        detail(r3)
                .andExpect(jsonPath("$.data.deleted").value(true))
                .andExpect(jsonPath("$.data.text").value("주문이 접수되면 푸시 알림을 보낸다."))
                .andExpect(jsonPath("$.data.section").value("3. 알림"));
        detail(999999999L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REQ_404_NOT_FOUND"));
    }

    // ---- REQ-03

    @Test
    void 우선순위를_고르면_AI_추천이_확정값이_된다() throws Exception {
        updatePriority(r1, owner, "{\"priority\": \"SHOULD\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requirementId").value(r1))
                .andExpect(jsonPath("$.data.priority").value("SHOULD"))
                .andExpect(jsonPath("$.data.priorityConfirmed").value(true));

        Map<String, Object> saved = jdbcTemplate.queryForMap(
                "SELECT priority, priority_confirmed FROM requirements WHERE requirement_id = ?", r1);
        assertThat(saved).containsEntry("priority", "SHOULD").containsEntry("priority_confirmed", true);
        list("?priority=SHOULD")
                .andExpect(jsonPath("$.data.items[0].label").value("R-01"))
                .andExpect(jsonPath("$.data.items[0].priorityConfirmed").value(true));

        // 이번엔 제외도 고를 수 있음
        updatePriority(r1, owner, "{\"priority\": \"EXCLUDED\"}").andExpect(jsonPath("$.data.priority").value("EXCLUDED"));
    }

    @Test
    void 우선순위_값이_없거나_틀리면_400() throws Exception {
        updatePriority(r1, owner, "{\"priority\": \"HIGH\"}").andExpect(status().isBadRequest());
        updatePriority(r1, owner, "{}").andExpect(status().isBadRequest());
        assertThat(jdbcTemplate.queryForObject("SELECT priority FROM requirements WHERE requirement_id = ?", String.class, r1))
                .isEqualTo("MUST");
    }

    @Test
    void 우선순위는_관리자_기획자만_바꾼다() throws Exception {
        String body = "{\"priority\": \"COULD\"}";

        updatePriority(r1, member("planner", "PLANNER", false), body).andExpect(status().isForbidden());
        updatePriority(r1, member("dev", "BACKEND", true), body).andExpect(status().isForbidden());
        updatePriority(r1, user("outsider", "외부인"), body).andExpect(status().isForbidden());
        updatePriority(999999999L, owner, body)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REQ_404_NOT_FOUND"));
    }

    private ResultActions updatePriority(long requirementId, User user, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/requirements/" + requirementId)
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private long requirement(int reqNo, String fields, String priority, boolean confirmed) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                VALUES (?, ?, CAST(? AS text[]), ?, ?, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId, reqNo, fields, priority, confirmed);
    }

    private void revision(long requirementId, long versionId, String text, String section, int start, String createdAt) {
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset, end_offset, created_at)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS timestamptz))
                """, requirementId, versionId, section, text, start, start + text.length(), createdAt);
    }

    private long issue(int issueNo, String status, long requirementId) {
        long issueId = jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, created_at, updated_at)
                VALUES (?, ?, '이슈', 'AI', 'POLICY', ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, issueNo, status);
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", issueId, requirementId);
        return issueId;
    }

    private ResultActions list(String query) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/" + projectId + "/requirements" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private ResultActions detail(long requirementId) throws Exception {
        return mockMvc.perform(get("/api/v1/requirements/" + requirementId).header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private User member(String localPart, String job) {
        return member(localPart, job, true);
    }

    private User member(String localPart, String job, boolean admin) {
        User user = user(localPart, localPart);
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
