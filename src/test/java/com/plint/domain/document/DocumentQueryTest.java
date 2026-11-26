package com.plint.domain.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;
import com.plint.infra.storage.FileStorage;

/**
 * 버전 목록 (DOC-03) · 버전 원문 (DOC-04) · 원문 검토 (DOC-10). 분석은 가짜 AI로 끝까지 돌려 이슈 하나를 만듦
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "storage.local-dir=build/test-storage")
class DocumentQueryTest {

    private static final String DOMAIN = "@query.test.plint";
    private static final String PLAN = """
            1. 개요
            반찬 픽업 예약 앱이다.
            2. 주문
            결제한 주문은 픽업 2시간 전까지
            앱에서 무료로 취소할 수 있다. 이후에는 취소 버튼을 숨긴다.
            """;
    private static final String ORDER_ANSWER = """
            {"requirements": [
              {"text": "결제한 주문은 픽업 2시간 전까지 무료로 취소할 수 있다.", "sentences": [2], "fields": ["POLICY"], "priority": "MUST"},
              {"text": "픽업 2시간 전이 지나면 취소 버튼을 숨긴다.", "sentences": [3], "fields": ["UX", "POLICY"], "priority": "SHOULD"}
            ]}
            """;
    private static final String JUDGE_ANSWER = """
            {"judgments": [{"pair": 1, "type": "AMBIGUOUS", "severity": "MEDIUM", "title": "2시간 전 무료 취소 ↔ 버튼 숨김",
              "reason": "버튼만 숨기는지 취소 자체를 막는지 불분명하다.", "sentences": [2, 3]}]}
            """;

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

    @Autowired
    private FileStorage fileStorage;

    @MockitoBean
    private ClaudeClient claudeClient;

    @MockitoBean
    private OpenAiEmbeddingClient embeddingClient;

    private User owner;
    private long teamId;
    private long projectId;
    private long versionId;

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
                .param("text", PLAN)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))));
        projectId = created.get("projectId").asLong();
        versionId = created.get("versionId").asLong();

        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("{\"requirements\": []}");
        when(claudeClient.askJson(anyString(), contains("[2] "), anyMap(), anyLong())).thenReturn(ORDER_ANSWER);
        when(claudeClient.askJson(anyString(), contains("[쌍 1]"), anyMap(), anyLong())).thenReturn(JUDGE_ANSWER);
        when(embeddingClient.embed(anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> {
                float[] vector = new float[OpenAiEmbeddingClient.DIMENSIONS];
                vector[0] = 1;
                return vector;
            }).toList();
        });
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String versions = "SELECT document_version_id FROM document_versions WHERE project_id IN (" + projects + ")";
            String requirements = "SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + ")";
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN (" + requirements + ")");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM document_sentences WHERE document_version_id IN (" + versions + ")");
            jdbcTemplate.update("DELETE FROM document_chunks WHERE document_version_id IN (" + versions + ")");
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    // ---- DOC-03 버전 목록

    @Test
    void 버전_목록은_최신순이고_새_버전_확인이_남은_버전은_고를_수_없다() throws Exception {
        long newer = addVersion(1, 1, "MATCHING");

        getJson("/api/v1/projects/" + projectId + "/versions", owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].versionId").value(newer))
                .andExpect(jsonPath("$.data[0].version").value("v1.1"))
                .andExpect(jsonPath("$.data[0].latest").value(true))
                .andExpect(jsonPath("$.data[0].selectable").value(false))
                .andExpect(jsonPath("$.data[1].versionId").value(versionId))
                .andExpect(jsonPath("$.data[1].version").value("v1"))
                .andExpect(jsonPath("$.data[1].source").value("PASTE"))
                .andExpect(jsonPath("$.data[1].latest").value(false))
                .andExpect(jsonPath("$.data[1].selectable").value(true))
                .andExpect(jsonPath("$.data[1].createdAt").value(org.hamcrest.Matchers.endsWith("+09:00")));
    }

    @Test
    void 버전_목록은_팀원_누구나_보고_팀_밖은_막는다() throws Exception {
        // 기획서 메뉴는 모든 직무에 보이고 기획 외 직무도 원문 확인에서 버전을 고름
        getJson("/api/v1/projects/" + projectId + "/versions", member("dev", "FRONTEND", false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        getJson("/api/v1/projects/" + projectId + "/versions", member("planner", "PLANNER", false))
                .andExpect(status().isOk());
        getJson("/api/v1/projects/" + projectId + "/versions", user("outsider", "외부인"))
                .andExpect(status().isForbidden());
    }

    // ---- DOC-04 버전 원문

    @Test
    void 버전_원문은_섹션_원문을_돌려주고_이전_버전은_읽기_전용() throws Exception {
        getJson("/api/v1/versions/" + versionId, member("dev", "BACKEND", false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value("v1"))
                .andExpect(jsonPath("$.data.latest").value(true))
                .andExpect(jsonPath("$.data.readOnly").value(false))
                .andExpect(jsonPath("$.data.status").value("EXTRACTED"))
                .andExpect(jsonPath("$.data.sections[0]").value("1. 개요"))
                .andExpect(jsonPath("$.data.sections[1]").value("2. 주문"))
                .andExpect(jsonPath("$.data.sections.length()").value(2))
                .andExpect(jsonPath("$.data.content.type").value("doc"))
                .andExpect(jsonPath("$.data.extractionChecks.length()").value(0))
                .andExpect(jsonPath("$.data.originalFileUrl").doesNotExist());

        addVersion(1, 1, "EXTRACTED");
        getJson("/api/v1/versions/" + versionId, owner)
                .andExpect(jsonPath("$.data.latest").value(false))
                .andExpect(jsonPath("$.data.readOnly").value(true));
    }

    @Test
    void 추출_확인_항목은_문단_위치로_글자_위치를_계산한다() throws Exception {
        jdbcTemplate.update("""
                UPDATE document_versions SET status = 'CHECKING', content = CAST(? AS jsonb) WHERE document_version_id = ?
                """, """
                {"type": "doc",
                 "attrs": {"extractionChecks": [
                   {"index": 1, "kind": "TABLE", "originalPage": 2, "status": "PENDING"},
                   {"index": 2, "kind": "TWO_COLUMN", "originalPage": 3, "status": "CONFIRMED"}]},
                 "content": [
                   {"type": "paragraph", "content": [{"type": "text", "text": "요금제"}]},
                   {"type": "paragraph", "attrs": {"extractionCheck": 1}, "content": [{"type": "text", "text": "a | b"}]},
                   {"type": "paragraph", "attrs": {"extractionCheck": 1}, "content": [{"type": "text", "text": "c | d"}]}]}
                """, versionId);

        // "요금제\na | b\nc | d" → 1번 항목은 4 ~ 15, 2번은 문단이 지워져 위치 없음
        getJson("/api/v1/versions/" + versionId, owner)
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.extractionChecks[0].index").value(1))
                .andExpect(jsonPath("$.data.extractionChecks[0].kind").value("TABLE"))
                .andExpect(jsonPath("$.data.extractionChecks[0].originalPage").value(2))
                .andExpect(jsonPath("$.data.extractionChecks[0].textStart").value(4))
                .andExpect(jsonPath("$.data.extractionChecks[0].textEnd").value(15))
                .andExpect(jsonPath("$.data.extractionChecks[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.extractionChecks[1].textStart").doesNotExist())
                .andExpect(jsonPath("$.data.extractionChecks[1].status").value("CONFIRMED"));
    }

    @Test
    void 원본_PDF는_10분_임시_링크로_로그인_없이_열고_고친_링크는_막는다() throws Exception {
        String key = "projects/" + projectId + "/versions/" + versionId + "-query-test.pdf";
        fileStorage.save(key, "%PDF-1.4 test".getBytes());
        jdbcTemplate.update("UPDATE document_versions SET file_key = ? WHERE document_version_id = ?", key, versionId);

        String url = data(getJson("/api/v1/versions/" + versionId, owner)).get("originalFileUrl").asString();
        URI uri = URI.create(url);

        mockMvc.perform(get(uri.getPath() + "?" + uri.getRawQuery()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(content().bytes("%PDF-1.4 test".getBytes()))
                // 프론트 화면 안(iframe)에 띄울 수 있게 파일 링크만 프론트 주소 허용
                .andExpect(header().doesNotExist("X-Frame-Options"))
                .andExpect(header().string("Content-Security-Policy", "frame-ancestors 'self' http://localhost:5173"));
        mockMvc.perform(get("/api/v1/versions/" + versionId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(owner.getId())))
                .andExpect(header().string("X-Frame-Options", "DENY"));
        mockMvc.perform(get(uri.getPath() + "?" + uri.getRawQuery().replace("query-test", "other")))
                .andExpect(status().isForbidden());
    }

    @Test
    void 버전_원문은_팀_멤버만_없는_버전은_404() throws Exception {
        getJson("/api/v1/versions/" + versionId, user("outsider", "외부인")).andExpect(status().isForbidden());
        getJson("/api/v1/versions/999999999", owner)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOC_404_VERSION_NOT_FOUND"));
    }

    // ---- DOC-10 원문 검토

    @Test
    void 분석_전에는_원문_검토를_볼_수_없다() throws Exception {
        getJson("/api/v1/versions/" + versionId + "/review", owner)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_ANALYZED"));
    }

    @Test
    void 원문_검토는_이슈_패널과_요구사항_밑줄과_진행률을_돌려준다() throws Exception {
        analyze();
        Map<String, Object> first = revision(1);
        Map<String, Object> second = revision(2);

        getJson("/api/v1/versions/" + versionId + "/review", member("dev", "BACKEND", false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issues.length()").value(1))
                .andExpect(jsonPath("$.data.issues[0].no").value(1))
                .andExpect(jsonPath("$.data.issues[0].label").value("I-01"))
                .andExpect(jsonPath("$.data.issues[0].title").value("2시간 전 무료 취소 ↔ 버튼 숨김"))
                .andExpect(jsonPath("$.data.issues[0].reason").value("버튼만 숨기는지 취소 자체를 막는지 불분명하다."))
                .andExpect(jsonPath("$.data.issues[0].detectType").value("AMBIGUOUS"))
                .andExpect(jsonPath("$.data.issues[0].severity").value("MEDIUM"))
                .andExpect(jsonPath("$.data.issues[0].location").value("2. 주문"))
                // 두 요구사항의 분야(POLICY · UX+POLICY)를 정해진 순서로 합침
                .andExpect(jsonPath("$.data.issues[0].fields[0]").value("POLICY"))
                .andExpect(jsonPath("$.data.issues[0].fields[1]").value("UX"))
                .andExpect(jsonPath("$.data.issues[0].fields.length()").value(2))
                .andExpect(jsonPath("$.data.issues[0].requestedToMe").value(false))
                .andExpect(jsonPath("$.data.marks.length()").value(2))
                .andExpect(jsonPath("$.data.marks[0].label").value("R-01"))
                .andExpect(jsonPath("$.data.marks[0].start").value(first.get("start_offset")))
                .andExpect(jsonPath("$.data.marks[0].end").value(first.get("end_offset")))
                .andExpect(jsonPath("$.data.marks[0].issueNos[0]").value(1))
                .andExpect(jsonPath("$.data.marks[0].recentlyChanged").value(false))
                .andExpect(jsonPath("$.data.marks[0].dimmed").value(false))
                .andExpect(jsonPath("$.data.marks[1].label").value("R-02"))
                .andExpect(jsonPath("$.data.marks[1].start").value(second.get("start_offset")))
                .andExpect(jsonPath("$.data.quoteMarks.length()").value(0))
                .andExpect(jsonPath("$.data.missingNotes.length()").value(0))
                .andExpect(jsonPath("$.data.progress.open").value(1))
                .andExpect(jsonPath("$.data.progress.resolved").value(0))
                .andExpect(jsonPath("$.data.progress.total").value(1))
                .andExpect(jsonPath("$.data.hiddenOtherField").value(0));
    }

    @Test
    void 해결_여부와_문제_묶음으로_거른다() throws Exception {
        analyze();
        String review = "/api/v1/versions/" + versionId + "/review";

        // 모호한 표현은 품질 묶음
        getJson(review + "?detectGroups=CONFLICT", owner).andExpect(jsonPath("$.data.issues.length()").value(0));
        getJson(review + "?detectGroups=QUALITY&detectGroups=CONFLICT", owner)
                .andExpect(jsonPath("$.data.issues.length()").value(1));
        getJson(review + "?detectGroups=OTHER", owner).andExpect(status().isBadRequest());

        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE project_id = ?", projectId);
        getJson(review, owner)
                .andExpect(jsonPath("$.data.issues.length()").value(0))
                .andExpect(jsonPath("$.data.marks.length()").value(0))
                .andExpect(jsonPath("$.data.progress.resolved").value(1));
        getJson(review + "?status=RESOLVED", owner).andExpect(jsonPath("$.data.issues.length()").value(1));
        getJson(review + "?status=ALL", owner).andExpect(jsonPath("$.data.issues.length()").value(1));
    }

    @Test
    void 분야를_고르면_다른_분야_이슈는_숨기고_다른_분야_밑줄은_흐리게() throws Exception {
        analyze();
        String review = "/api/v1/versions/" + versionId + "/review";

        // 요구사항 분야가 정책 · 화면이라 기술이면 숨김 (심각도 중간)
        getJson(review + "?field=TECH", owner)
                .andExpect(jsonPath("$.data.issues.length()").value(0))
                .andExpect(jsonPath("$.data.hiddenOtherField").value(1))
                .andExpect(jsonPath("$.data.progress.total").value(0));
        // 화면이면 보이고, 정책만인 R-01 밑줄은 흐리게
        getJson(review + "?field=UX", owner)
                .andExpect(jsonPath("$.data.issues.length()").value(1))
                .andExpect(jsonPath("$.data.marks[0].dimmed").value(true))
                .andExpect(jsonPath("$.data.marks[1].dimmed").value(false));
        // 심각도 높음은 분야와 상관없이 보임
        jdbcTemplate.update("UPDATE issues SET severity = 'HIGH' WHERE project_id = ?", projectId);
        getJson(review + "?field=TECH", owner).andExpect(jsonPath("$.data.issues.length()").value(1));
    }

    @Test
    void 나에게_온_의견_요청과_앞_버전과_달라진_문장을_표시한다() throws Exception {
        analyze();
        long issueId = jdbcTemplate.queryForObject("SELECT issue_id FROM issues WHERE project_id = ?", Long.class, projectId);
        long requestId = jdbcTemplate.queryForObject("""
                INSERT INTO opinion_requests (issue_id, requested_by, content, created_at) VALUES (?, ?, '의견 부탁', now())
                RETURNING opinion_request_id
                """, Long.class, issueId, owner.getId());
        User planner = member("planner", "PLANNER", false);
        jdbcTemplate.update("INSERT INTO opinions (opinion_request_id, user_id) VALUES (?, ?)", requestId, planner.getId());

        getJson("/api/v1/versions/" + versionId + "/review", planner)
                .andExpect(jsonPath("$.data.issues[0].requestedToMe").value(true));
        getJson("/api/v1/versions/" + versionId + "/review", owner)
                .andExpect(jsonPath("$.data.issues[0].requestedToMe").value(false));

        // 새 버전 v1.1에서 R-01 문장만 바뀜
        long newer = addVersion(1, 1, "READY");
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset, end_offset, created_at)
                SELECT requirement_id, ?, section_title,
                       CASE WHEN rr.text LIKE '결제한%' THEN '결제한 주문은 픽업 3시간 전까지 취소할 수 있다.' ELSE rr.text END,
                       start_offset, end_offset, now()
                FROM requirement_revisions rr WHERE rr.document_version_id = ?
                """, newer, versionId);

        getJson("/api/v1/versions/" + newer + "/review", owner)
                .andExpect(jsonPath("$.data.issues.length()").value(1))
                .andExpect(jsonPath("$.data.marks[0].label").value("R-01"))
                .andExpect(jsonPath("$.data.marks[0].recentlyChanged").value(true))
                .andExpect(jsonPath("$.data.marks[1].recentlyChanged").value(false));
    }

    private void analyze() throws Exception {
        long jobId = data(mockMvc.perform(post("/api/v1/versions/" + versionId + "/analyze")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)))).get("jobId").asLong();
        for (int i = 0; i < 50; i++) {
            String status = jdbcTemplate.queryForObject("SELECT status FROM ai_jobs WHERE ai_job_id = ?", String.class, jobId);
            if ("DONE".equals(status)) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("분석이 끝나지 않음");
    }

    private Map<String, Object> revision(int reqNo) {
        return jdbcTemplate.queryForMap("""
                SELECT rr.start_offset, rr.end_offset FROM requirement_revisions rr
                JOIN requirements r ON r.requirement_id = rr.requirement_id
                WHERE r.project_id = ? AND r.req_no = ? AND rr.document_version_id = ?
                """, projectId, reqNo, versionId);
    }

    private long addVersion(int major, int minor, String status) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, ?, ?, 'UPLOAD', '{"type": "doc", "content": []}', ?, ?, now()) RETURNING document_version_id
                """, Long.class, projectId, major, minor, status, owner.getId());
    }

    private ResultActions getJson(String url, User user) throws Exception {
        return mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, bearer(user)));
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
