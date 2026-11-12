package com.plint.domain.version;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 버전 비교 (DOC-14) · 버전 타임라인 (DOC-15).
 * v1(R-01 · R-02 · R-03) → v1.1(결정 I-01로 R-01 바뀜) → v2(R-02 바뀜, R-03 빠짐, R-04~R-09 새로 생김, I-02 찾음)
 */
@SpringBootTest
@AutoConfigureMockMvc
class VersionHistoryApiTest {

    private static final String DOMAIN = "@versionhistory.test.plint";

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
    private long teamId;
    private long projectId;
    private long v1;
    private long v11;
    private long v2;
    private long r1;
    private long r2;
    private long r3;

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
        v1 = created.get("versionId").asLong();
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY', created_at = '2026-10-01 10:00+09' "
                + "WHERE document_version_id = ?", v1);
        v11 = version(1, 1, "DECISION", "2026-10-15 10:00+09");
        v2 = version(2, 0, "UPLOAD", "2026-10-20 10:00+09");
        developer = member("dev", "박도현", "FRONTEND");

        r1 = requirement(1);
        r2 = requirement(2);
        r3 = requirement(3);
        revision(r1, v1, "주문 취소는 픽업 2시간 전까지 할 수 있다.");
        revision(r2, v1, "취소 기한이 지나면 취소 버튼을 숨긴다.");
        revision(r3, v1, "주문이 접수되면 푸시 알림을 보낸다.");
        revision(r1, v11, "주문 취소는 픽업 3시간 전까지 할 수 있다.");
        revision(r2, v11, "취소 기한이 지나면 취소 버튼을 숨긴다.");
        revision(r3, v11, "주문이 접수되면 푸시 알림을 보낸다.");
        revision(r1, v2, "주문 취소는 픽업 3시간 전까지 할 수 있다.");
        revision(r2, v2, "취소 기한이 지나면 취소 버튼을 비활성화한다.");
        for (int no = 4; no <= 9; no++) {
            revision(requirement(no), v2, "새 요구사항 " + no);
        }

        long i1 = issue(1, "취소 기한", v1, "APPLIED");
        long decision = jdbcTemplate.queryForObject("""
                INSERT INTO decisions (issue_id, result, reason, decided_by, applied_version_id, decided_at)
                VALUES (?, 'APPROVED', '픽업 준비 시간', ?, ?, '2026-10-14 14:00+09') RETURNING decision_id
                """, Long.class, i1, owner.getId(), v11);
        jdbcTemplate.update("""
                INSERT INTO decision_changes (decision_id, requirement_id, before_text, after_text)
                VALUES (?, ?, '주문 취소는 픽업 2시간 전까지 할 수 있다.', '주문 취소는 픽업 3시간 전까지 할 수 있다.')
                """, decision, r1);
        issue(2, "알림 누락", v2, "DISCUSSION");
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
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 버전_단계마다_바뀐_요구사항을_5줄까지_보여준다() throws Exception {
        compare(v1, v2, null, owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.from.version").value("v1"))
                .andExpect(jsonPath("$.data.to.version").value("v2"))
                .andExpect(jsonPath("$.data.steps.length()").value(2))
                .andExpect(jsonPath("$.data.steps[0].version").value("v1.1"))
                .andExpect(jsonPath("$.data.steps[0].date").value("2026-10-15"))
                .andExpect(jsonPath("$.data.steps[0].reason").value("DECISION"))
                .andExpect(jsonPath("$.data.steps[0].counts.modified").value(1))
                .andExpect(jsonPath("$.data.steps[0].rows[0].type").value("MODIFIED"))
                .andExpect(jsonPath("$.data.steps[0].rows[0].label").value("R-01"))
                .andExpect(jsonPath("$.data.steps[0].rows[0].section").value("2. 주문"))
                .andExpect(jsonPath("$.data.steps[0].rows[0].oldText").value("주문 취소는 픽업 2시간 전까지 할 수 있다."))
                .andExpect(jsonPath("$.data.steps[0].rows[0].newText").value("주문 취소는 픽업 3시간 전까지 할 수 있다."))
                .andExpect(jsonPath("$.data.steps[0].rows[0].decisionLabel").value("I-01"))
                .andExpect(jsonPath("$.data.steps[0].more").value(0))
                .andExpect(jsonPath("$.data.steps[1].reason").value("UPLOAD"))
                .andExpect(jsonPath("$.data.steps[1].counts.modified").value(1))
                .andExpect(jsonPath("$.data.steps[1].counts.added").value(6))
                .andExpect(jsonPath("$.data.steps[1].counts.deleted").value(1))
                .andExpect(jsonPath("$.data.steps[1].rows.length()").value(5))
                .andExpect(jsonPath("$.data.steps[1].rows[0].label").value("R-02"))
                .andExpect(jsonPath("$.data.steps[1].rows[0].decisionLabel").doesNotExist())
                .andExpect(jsonPath("$.data.steps[1].rows[1].type").value("DELETED"))
                .andExpect(jsonPath("$.data.steps[1].rows[1].newText").doesNotExist())
                .andExpect(jsonPath("$.data.steps[1].rows[2].type").value("ADDED"))
                .andExpect(jsonPath("$.data.steps[1].more").value(3))
                .andExpect(jsonPath("$.data.newIssues.length()").value(1))
                .andExpect(jsonPath("$.data.newIssues[0].label").value("I-02"))
                .andExpect(jsonPath("$.data.newIssues[0].detectType").value("AMBIGUOUS"))
                .andExpect(jsonPath("$.data.newIssues[0].version").value("v2"));

        mockMvc.perform(get("/api/v1/projects/" + projectId + "/compare")
                        .param("from", String.valueOf(v1))
                        .param("to", String.valueOf(v2))
                        .param("all", "true")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.steps[1].rows.length()").value(8))
                .andExpect(jsonPath("$.data.steps[1].more").value(0));

        compare(v11, v2, "DELETED", owner)
                .andExpect(jsonPath("$.data.steps.length()").value(1))
                .andExpect(jsonPath("$.data.steps[0].counts.added").value(6))
                .andExpect(jsonPath("$.data.steps[0].rows.length()").value(1))
                .andExpect(jsonPath("$.data.steps[0].rows[0].label").value("R-03"))
                .andExpect(jsonPath("$.data.newIssues.length()").value(0));
        compare(v11, v2, "NEW_ISSUE", owner)
                .andExpect(jsonPath("$.data.steps[0].rows.length()").value(0))
                .andExpect(jsonPath("$.data.newIssues.length()").value(1));
    }

    @Test
    void 잘못된_구간_권한_분석_전_버전을_막는다() throws Exception {
        compare(v2, v1, null, owner).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DOC_400_INVALID_RANGE"));
        compare(v1, v1, null, owner).andExpect(status().isBadRequest());
        compare(v1, v2, "ETC", owner).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
        compare(v1, 999999999L, null, owner).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOC_404_VERSION_NOT_FOUND"));
        compare(v1, v2, null, developer).andExpect(status().isForbidden());
        jdbcTemplate.update("UPDATE document_versions SET status = 'ANALYZING' WHERE document_version_id = ?", v2);
        compare(v1, v2, null, owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_ANALYZED"));
    }

    @Test
    void 타임라인은_버전_흐름과_결정의_버전별_상태를_계산한다() throws Exception {
        jdbcTemplate.update("UPDATE issues SET created_at = '2026-10-02 10:00+09' WHERE project_id = ? AND issue_no = 1",
                projectId);
        long held = issue(4, "보류 이슈", v1, "HELD");
        jdbcTemplate.update("UPDATE issues SET created_at = '2026-10-05 10:00+09' WHERE issue_id = ?", held);
        decision(3, r3, "주문이 접수되면 푸시 알림을 보낸다.", "2026-10-14 15:00+09");
        decision(5, r2, "취소 기한이 지나면 취소 버튼을 숨긴다.", "2026-10-14 16:00+09");

        mockMvc.perform(get("/api/v1/projects/" + projectId + "/timeline").param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versions.length()").value(3))
                .andExpect(jsonPath("$.data.versions[0].version").value("v1"))
                .andExpect(jsonPath("$.data.versions[0].date").value("2026-10-01"))
                .andExpect(jsonPath("$.data.versions[0].requirementCount").value(3))
                .andExpect(jsonPath("$.data.versions[0].openIssueCount").value(1))
                .andExpect(jsonPath("$.data.versions[1].source").value("DECISION"))
                .andExpect(jsonPath("$.data.versions[2].requirementCount").value(8))
                .andExpect(jsonPath("$.data.versions[2].openIssueCount").value(2))
                .andExpect(jsonPath("$.data.decisions.totalElements").value(3))
                .andExpect(jsonPath("$.data.decisions.totalPages").value(2))
                .andExpect(jsonPath("$.data.decisions.items.length()").value(2))
                .andExpect(jsonPath("$.data.decisions.items[0].label").value("I-05"))
                .andExpect(jsonPath("$.data.decisions.items[0].appliedVersion").value("v1.1"))
                .andExpect(jsonPath("$.data.decisions.items[0].states['v1']").doesNotExist())
                .andExpect(jsonPath("$.data.decisions.items[0].states['v1.1']").value("APPLIED"))
                .andExpect(jsonPath("$.data.decisions.items[0].states['v2']").value("RECHECK"))
                .andExpect(jsonPath("$.data.decisions.items[1].label").value("I-03"))
                .andExpect(jsonPath("$.data.decisions.items[1].states['v2']").value("INVALID"));

        mockMvc.perform(get("/api/v1/projects/" + projectId + "/timeline").param("page", "2").param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.decisions.items[0].label").value("I-01"))
                .andExpect(jsonPath("$.data.decisions.items[0].decidedAt").value("2026-10-14"))
                .andExpect(jsonPath("$.data.decisions.items[0].states['v2']").value("KEPT"))
                .andExpect(jsonPath("$.data.decisions.hasNext").value(false));

        mockMvc.perform(get("/api/v1/projects/" + projectId + "/timeline")
                        .header(HttpHeaders.AUTHORIZATION, bearer(developer)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/projects/" + projectId + "/timeline").param("size", "0")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isBadRequest());
    }

    // v1.1에 반영된 승인 결정
    private void decision(int issueNo, long requirementId, String afterText, String decidedAt) {
        long issueId = issue(issueNo, "결정 " + issueNo, v1, "APPLIED");
        long decision = jdbcTemplate.queryForObject("""
                INSERT INTO decisions (issue_id, result, reason, decided_by, applied_version_id, decided_at)
                VALUES (?, 'APPROVED', '이유', ?, ?, CAST(? AS timestamptz)) RETURNING decision_id
                """, Long.class, issueId, owner.getId(), v11, decidedAt);
        jdbcTemplate.update("""
                INSERT INTO decision_changes (decision_id, requirement_id, before_text, after_text) VALUES (?, ?, NULL, ?)
                """, decision, requirementId, afterText);
    }

    private ResultActions compare(long from, long to, String kind, User user) throws Exception {
        var request = get("/api/v1/projects/" + projectId + "/compare")
                .param("from", String.valueOf(from))
                .param("to", String.valueOf(to))
                .header(HttpHeaders.AUTHORIZATION, bearer(user));
        if (kind != null) {
            request.param("kind", kind);
        }
        return mockMvc.perform(request);
    }

    private long version(int major, int minor, String source, String createdAt) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, ?, ?, ?, '{"type": "doc", "content": []}', 'READY', ?, CAST(? AS timestamptz))
                RETURNING document_version_id
                """, Long.class, projectId, major, minor, source, owner.getId(), createdAt);
    }

    private long requirement(int reqNo) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                VALUES (?, ?, '{POLICY}', 'MUST', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId, reqNo);
    }

    private void revision(long requirementId, long versionId, String text) {
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset,
                                                   end_offset, created_at)
                VALUES (?, ?, '2. 주문', ?, 0, ?, now())
                """, requirementId, versionId, text, text.length());
    }

    private long issue(int issueNo, String title, long versionId, String status) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, detect_type, status, severity,
                                    detected_version_id, created_at, updated_at)
                VALUES (?, ?, ?, 'AI', 'POLICY', 'AMBIGUOUS', ?, 'HIGH', ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, issueNo, title, status, versionId);
    }

    private User member(String localPart, String name, String job) {
        User user = user(localPart, name);
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, false, false, 'ACTIVE', now(), now()) RETURNING team_member_id
                """, Long.class, teamId, user.getId());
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
