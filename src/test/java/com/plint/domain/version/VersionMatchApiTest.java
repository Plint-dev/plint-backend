package com.plint.domain.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

@SpringBootTest
@AutoConfigureMockMvc
class VersionMatchApiTest {

    private static final String DOMAIN = "@version.test.plint";

    private static final String V1 = """
            1. 개요
            반찬 픽업 예약 앱이다.
            2. 주문
            결제한 주문은 픽업 2시간 전까지 무료로 취소할 수 있다. 픽업 2시간이 지나면 취소 버튼을 숨긴다.
            3. 회원
            회원은 이메일로 가입한다.
            """;

    // 2. 주문만 고치고 4. 알림을 새로 넣음 (1 · 3은 그대로)
    private static final String V2 = """
            1. 개요
            반찬 픽업 예약 앱이다.
            2. 주문
            결제한 주문은 픽업 1시간 전까지 무료로 취소할 수 있다. 픽업 1시간이 지나면 취소 버튼을 비활성으로 둔다.
            3. 회원
            회원은 이메일로 가입한다.
            4. 알림
            픽업 30분 전에 알림을 보낸다.
            """;

    // 2. 주문의 버튼 문장에서 "취소"만 지움 (일부만 고친 문장)
    private static final String V2_TRIM = """
            1. 개요
            반찬 픽업 예약 앱이다.
            2. 주문
            결제한 주문은 픽업 1시간 전까지 무료로 취소할 수 있다. 픽업 2시간이 지나면 버튼을 숨긴다.
            3. 회원
            회원은 이메일로 가입한다.
            4. 알림
            픽업 30분 전에 알림을 보낸다.
            """;

    private static final String CANCEL_V1 = "결제한 주문은 픽업 2시간 전까지 무료로 취소할 수 있다.";
    private static final String HIDE_V1 = "픽업 2시간이 지나면 취소 버튼을 숨긴다.";
    private static final String MEMBER = "회원은 이메일로 가입한다.";
    private static final String CANCEL_V2 = "결제한 주문은 픽업 1시간 전까지 무료로 취소할 수 있다.";
    private static final String HIDE_V2 = "픽업 1시간이 지나면 취소 버튼을 비활성으로 둔다.";
    private static final String NOTICE = "픽업 30분 전에 알림을 보낸다.";
    private static final String HIDE_TRIM = "픽업 2시간이 지나면 버튼을 숨긴다.";

    // 취소 문장끼리는 거의 같고(0.99, 바로 고친 것), 버튼 문장끼리는 애매하게(0.71, LLM에 물음), 나머지는 서로 다름
    private static final Map<String, float[]> VECTORS = Map.of(
            CANCEL_V1, vector(1, 0, 0, 0, 0, 0),
            CANCEL_V2, vector(1, 0.1f, 0, 0, 0, 0),
            HIDE_V1, vector(0, 0, 1, 0, 0, 0),
            HIDE_V2, vector(0, 0, 1, 1, 0, 0),
            HIDE_TRIM, vector(0, 0, 1, 1, 0, 0),
            MEMBER, vector(0, 0, 0, 0, 1, 0),
            NOTICE, vector(0, 0, 0, 0, 0, 1));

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

    @MockitoBean
    private ClaudeClient claudeClient;

    @MockitoBean
    private OpenAiEmbeddingClient embeddingClient;

    private User owner;
    private long teamId;
    private long projectId;
    private long v1;

    // 대표(관리자 기획자)가 v1을 올려 분석까지 마침: R-01 취소 · R-02 버튼 · R-03 회원
    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"), owner)).get("teamId").asLong();

        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("{\"requirements\": []}");
        when(claudeClient.askJson(anyString(), contains("2시간 전까지"), anyMap(), anyLong())).thenReturn("""
                {"requirements": [
                  {"text": "%s", "sentences": [2], "fields": ["POLICY"], "priority": "MUST"},
                  {"text": "%s", "sentences": [3], "fields": ["UX"], "priority": "SHOULD"}]}
                """.formatted(CANCEL_V1, HIDE_V1));
        when(claudeClient.askJson(anyString(), contains(MEMBER), anyMap(), anyLong())).thenReturn("""
                {"requirements": [{"text": "%s", "sentences": [4], "fields": ["POLICY"], "priority": "MUST"}]}
                """.formatted(MEMBER));
        when(claudeClient.askJson(anyString(), contains("1시간 전까지"), anyMap(), anyLong())).thenReturn("""
                {"requirements": [
                  {"text": "%s", "sentences": [2], "fields": ["POLICY"], "priority": "MUST"},
                  {"text": "%s", "sentences": [3], "fields": ["UX"], "priority": "SHOULD"}]}
                """.formatted(CANCEL_V2, HIDE_V2));
        when(claudeClient.askJson(anyString(), contains("30분 전에"), anyMap(), anyLong())).thenReturn("""
                {"requirements": [{"text": "%s", "sentences": [5], "fields": ["UX"], "priority": "SHOULD"}]}
                """.formatted(NOTICE));
        when(claudeClient.askJson(anyString(), contains("[쌍 1]"), anyMap(), anyLong())).thenReturn("{\"judgments\": []}");
        judgeMatch("SAME_EDITED", 0.5);
        when(embeddingClient.embed(anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> VECTORS.getOrDefault(text, vector(0, 0, 0, 0, 0, 0, 1))).toList();
        });

        JsonNode created = data(perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .param("name", "반찬앱").param("text", V1), owner));
        projectId = created.get("projectId").asLong();
        v1 = created.get("versionId").asLong();
        assertThat(waitForJob(analyze(v1).get("jobId").asLong())).isEqualTo("DONE");
        assertThat(versionStatus(v1)).isEqualTo("READY");
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String versions = "SELECT document_version_id FROM document_versions WHERE project_id IN (" + projects + ")";
            String requirements = "SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + ")";
            for (int i = 0; i < 50 && jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai_jobs WHERE project_id IN ("
                    + projects + ") AND status IN ('QUEUED', 'RUNNING')", Integer.class) > 0; i++) {
                Thread.sleep(100);
            }
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM task_update_items WHERE task_update_batch_id IN "
                    + "(SELECT task_update_batch_id FROM task_update_batches WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM task_update_batches WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM notifications WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM version_matches WHERE to_version_id IN (" + versions + ")");
            jdbcTemplate.update("DELETE FROM conflict_candidates WHERE document_version_id IN (" + versions + ")");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("UPDATE requirements SET deleted_in_version_id = NULL WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN (" + requirements + ")");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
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

    @Test
    void 새_버전을_올리면_안_바뀐_문단은_옮기고_애매한_짝만_확인한_뒤_완료한다() throws Exception {
        long buttonIssue = issueOn(requirementId(2));

        JsonNode uploaded = data(upload(V2).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.version").value("v2"))
                .andExpect(jsonPath("$.data.next").value("ANALYZE")));
        long v2 = uploaded.get("versionId").asLong();
        // 분석 전(추출 확인 중)에 두고 나간 v2는 버전 목록에 안 보이고, 다시 올리면 같은 v2를 새 파일로 바꿔 이어 씀
        perform(get("/api/v1/projects/" + projectId + "/versions"), owner)
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].version").value("v1"))
                .andExpect(jsonPath("$.data[0].latest").value(true));
        upload(V2).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.versionId").value(v2))
                .andExpect(jsonPath("$.data.version").value("v2"));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM document_versions WHERE project_id = ?",
                Integer.class, projectId)).isEqualTo(2);

        JsonNode job = analyze(v2);
        assertThat(job.get("kind").asString()).isEqualTo("VERSION_MATCH");
        assertThat(waitForJob(job.get("jobId").asLong())).isEqualTo("DONE");
        assertThat(versionStatus(v2)).isEqualTo("MATCHING");
        upload(V2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_VERSION_CHECK_REMAINING"));
        // 확인 중인 v2 문장은 확정 전이라 요구사항 상세에는 v1 문장 그대로
        perform(get("/api/v1/requirements/" + requirementId(1)), owner)
                .andExpect(jsonPath("$.data.text").value(CANCEL_V1))
                .andExpect(jsonPath("$.data.deleted").value(false));
        // 안 바뀐 3. 회원은 다시 뽑지 않음 (v1 때 한 번만)
        verify(claudeClient, times(1)).askJson(anyString(), contains(MEMBER), anyMap(), anyLong());
        assertThat(revisionText(requirementId(3), v2)).isEqualTo(MEMBER);
        // 거의 같은 취소 문장은 바로 R-01을 고친 것으로
        assertThat(revisionText(requirementId(1), v2)).isEqualTo(CANCEL_V2);

        long matchId = data(perform(get("/api/v1/versions/" + v2 + "/matches"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.from").value("v1"))
                .andExpect(jsonPath("$.data.to").value("v2"))
                .andExpect(jsonPath("$.data.remaining").value(1))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].label").value("R-02"))
                .andExpect(jsonPath("$.data.items[0].oldText").value(HIDE_V1))
                .andExpect(jsonPath("$.data.items[0].newText").value(HIDE_V2))
                .andExpect(jsonPath("$.data.items[0].aiChoice").value("SAME_EDITED"))
                .andExpect(jsonPath("$.data.items[0].finalChoice").doesNotExist()))
                .get("items").get(0).get("matchId").asLong();
        perform(get("/api/v1/versions/" + v2 + "/matches").param("needsReview", "false"), owner)
                .andExpect(jsonPath("$.data.items.length()").value(4));
        perform(get("/api/v1/versions/" + v2 + "/matches"), user("outsider", "외부인"))
                .andExpect(status().isForbidden());

        complete(v2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_VERSION_CHECK_REMAINING"));
        choose(matchId, "SURE").andExpect(status().isBadRequest());
        choose(matchId, "NEW").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remaining").value(0))
                .andExpect(jsonPath("$.data.nextMatchId").doesNotExist());

        long reverify = data(complete(v2).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.kind").value("REVERIFY"))
                .andExpect(jsonPath("$.data.closedIssues").value(1))
                .andExpect(jsonPath("$.data.taskUpdateBatchId").doesNotExist())).get("jobId").asLong();
        assertThat(versionStatus(v2)).isEqualTo("READY");
        // 새로 생긴 문장으로 골라 R-02는 v2에서 빠지고, 버튼 문장은 새 번호로
        assertThat(jdbcTemplate.queryForObject("SELECT deleted_in_version_id FROM requirements WHERE requirement_id = ?",
                Long.class, requirementId(2))).isEqualTo(v2);
        assertThat(jdbcTemplate.queryForList("""
                SELECT r.req_no FROM requirements r JOIN requirement_revisions rr ON rr.requirement_id = r.requirement_id
                WHERE rr.document_version_id = ? AND rr.text = ?
                """, Integer.class, v2, HIDE_V2)).hasSize(1).doesNotContain(2);
        assertThat(jdbcTemplate.queryForMap("SELECT status, close_reason FROM issues WHERE issue_id = ?", buttonIssue))
                .containsEntry("status", "CLOSED").containsEntry("close_reason", "REQ_REPLACED");
        assertThat(waitForJob(reverify)).isEqualTo("DONE");

        choose(matchId, "SAME_EDITED").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_MATCH_LOCKED"));
    }

    @Test
    void 문장_일부만_지운_짝은_AI에_묻지_않고_같은_요구사항으로_본다() throws Exception {
        when(claudeClient.askJson(anyString(), contains("2시간이 지나면 버튼을"), anyMap(), anyLong())).thenReturn("""
                {"requirements": [
                  {"text": "%s", "sentences": [2], "fields": ["POLICY"], "priority": "MUST"},
                  {"text": "%s", "sentences": [3], "fields": ["UX"], "priority": "SHOULD"}]}
                """.formatted(CANCEL_V2, HIDE_TRIM));
        long v2 = data(upload(V2_TRIM)).get("versionId").asLong();

        assertThat(waitForJob(analyze(v2).get("jobId").asLong())).isEqualTo("DONE");
        // 유사도는 애매(0.71)하지만 앞 · 뒤가 그대로라 사람 확인 없이 바로 완료
        verify(claudeClient, never()).askJson(anyString(), contains("[짝 1]"), anyMap(), anyLong());
        assertThat(versionStatus(v2)).isEqualTo("READY");
        assertThat(revisionText(requirementId(2), v2)).isEqualTo(HIDE_TRIM);
    }

    @Test
    void AI가_조금_덜_확신해도_기준_0점7_이상이면_사람_확인_없이_완료한다() throws Exception {
        judgeMatch("SAME_EDITED", 0.75);
        long v2 = data(upload(V2)).get("versionId").asLong();

        assertThat(waitForJob(analyze(v2).get("jobId").asLong())).isEqualTo("DONE");
        assertThat(versionStatus(v2)).isEqualTo("READY");
        assertThat(revisionText(requirementId(2), v2)).isEqualTo(HIDE_V2);
    }

    @Test
    void AI_추천을_한_번에_적용하면_남은_항목이_AI_답으로_정해지고_확인을_마칠_수_있다() throws Exception {
        long v2 = data(upload(V2)).get("versionId").asLong();
        acceptAi(v2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_ANALYZED"));
        assertThat(waitForJob(analyze(v2).get("jobId").asLong())).isEqualTo("DONE");
        assertThat(versionStatus(v2)).isEqualTo("MATCHING");

        perform(post("/api/v1/versions/" + v2 + "/matches/accept-ai"), user("outsider", "외부인"))
                .andExpect(status().isForbidden());
        acceptAi(v2).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied").value(1))
                .andExpect(jsonPath("$.data.remaining").value(0));
        perform(get("/api/v1/versions/" + v2 + "/matches"), owner)
                .andExpect(jsonPath("$.data.remaining").value(0))
                .andExpect(jsonPath("$.data.items[0].finalChoice").value("SAME_EDITED"));
        // 이미 정해진 항목은 다시 바꾸지 않음
        acceptAi(v2).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied").value(0))
                .andExpect(jsonPath("$.data.remaining").value(0));

        complete(v2).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.closedIssues").value(0));
        assertThat(versionStatus(v2)).isEqualTo("READY");
        assertThat(revisionText(requirementId(2), v2)).isEqualTo(HIDE_V2);
        acceptAi(v2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_MATCH_LOCKED"));
    }

    @Test
    void 사람이_먼저_고른_항목은_AI_추천을_적용해도_그대로다() throws Exception {
        long v2 = data(upload(V2)).get("versionId").asLong();
        assertThat(waitForJob(analyze(v2).get("jobId").asLong())).isEqualTo("DONE");
        long matchId = data(perform(get("/api/v1/versions/" + v2 + "/matches"), owner))
                .get("items").get(0).get("matchId").asLong();
        choose(matchId, "NEW").andExpect(status().isOk());

        acceptAi(v2).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied").value(0))
                .andExpect(jsonPath("$.data.remaining").value(0));
        perform(get("/api/v1/versions/" + v2 + "/matches"), owner)
                .andExpect(jsonPath("$.data.items[0].finalChoice").value("NEW"));
    }

    @Test
    void 확인할_항목_없이_바로_완료해도_바뀐_요구사항으로_태스크_갱신안을_만든다() throws Exception {
        judgeMatch("SAME_EDITED", 0.95);
        // AI가 만든 태스크가 있어야 갱신안을 만듦 (R-02 버튼 숨김)
        jdbcTemplate.update("""
                INSERT INTO tasks (project_id, task_no, requirement_id, title, status, created_via, created_at, updated_at)
                VALUES (?, 1, ?, '취소 버튼 숨김', 'TODO', 'AI', now(), now())
                """, projectId, requirementId(2));
        long v2 = data(upload(V2)).get("versionId").asLong();

        assertThat(waitForJob(analyze(v2).get("jobId").asLong())).isEqualTo("DONE");
        assertThat(versionStatus(v2)).isEqualTo("READY");
        assertThat(jdbcTemplate.queryForList(
                "SELECT trigger_type FROM task_update_batches WHERE project_id = ? AND trigger_version_id = ?",
                String.class, projectId, v2)).containsExactly("NEW_VERSION");
    }

    @Test
    void AI가_확신하면_바로_완료하고_재검사에서_풀린_충돌은_알림만_준다() throws Exception {
        judgeMatch("SAME_EDITED", 0.95);
        // 취소 ↔ 버튼 충돌 이슈가 열려 있고, 재검사에서 두 문장이 이제 충돌이 아니라고 나옴
        long conflict = issueOn(requirementId(1));
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", conflict, requirementId(2));
        jdbcTemplate.update("UPDATE issues SET source = 'AI', detect_type = 'CONTRADICTION', assignee_id = ? WHERE issue_id = ?",
                owner.getId(), conflict);
        when(claudeClient.askJson(anyString(), contains("[쌍 1]"), anyMap(), anyLong())).thenReturn("""
                {"judgments": [{"pair": 1, "type": "NONE", "severity": "NONE", "title": "", "reason": "", "sentences": []}]}
                """);
        long v2 = data(upload(V2)).get("versionId").asLong();

        assertThat(waitForJob(analyze(v2).get("jobId").asLong())).isEqualTo("DONE");
        Long reverify = jdbcTemplate.queryForObject(
                "SELECT ai_job_id FROM ai_jobs WHERE target_id = ? AND kind = 'REVERIFY'", Long.class, v2);
        assertThat(waitForJob(reverify)).isEqualTo("DONE");
        // 이슈는 닫지 않고 담당자에게 알림만
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM issues WHERE issue_id = ?", String.class, conflict))
                .isEqualTo("DISCUSSION");
        assertThat(jdbcTemplate.queryForList("SELECT payload ->> 'issueId' FROM notifications WHERE user_id = ? AND type = ?",
                String.class, owner.getId(), "ISSUE_MAYBE_RESOLVED")).containsExactly(String.valueOf(conflict));

        assertThat(versionStatus(v2)).isEqualTo("READY");
        assertThat(revisionText(requirementId(2), v2)).isEqualTo(HIDE_V2);
        // 새 문단의 알림 문장은 새 번호 R-04
        assertThat(jdbcTemplate.queryForObject("""
                SELECT r.req_no FROM requirements r JOIN requirement_revisions rr ON rr.requirement_id = r.requirement_id
                WHERE rr.document_version_id = ? AND rr.text = ?
                """, Integer.class, v2, NOTICE)).isEqualTo(4);
    }

    @Test
    void 새_버전에서_빠진_요구사항의_열린_이슈는_요구사항_삭제로_닫는다() throws Exception {
        judgeMatch("SAME_EDITED", 0.95);
        long memberIssue = issueOn(requirementId(3));
        long cancelIssue = issueOn(requirementId(1));
        // 3. 회원 문단을 뺀 v2 → R-03은 DELETED
        long v2 = data(upload(V2.replace("3. 회원\n" + MEMBER + "\n", ""))).get("versionId").asLong();

        assertThat(waitForJob(analyze(v2).get("jobId").asLong())).isEqualTo("DONE");
        assertThat(versionStatus(v2)).isEqualTo("READY");
        assertThat(jdbcTemplate.queryForObject("SELECT deleted_in_version_id FROM requirements WHERE requirement_id = ?",
                Long.class, requirementId(3))).isEqualTo(v2);
        assertThat(jdbcTemplate.queryForMap("SELECT status, close_reason FROM issues WHERE issue_id = ?", memberIssue))
                .containsEntry("status", "CLOSED").containsEntry("close_reason", "REQ_DELETED");
        // 남아 있는 요구사항의 이슈는 그대로
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM issues WHERE issue_id = ?", String.class, cancelIssue))
                .isEqualTo("DISCUSSION");
        perform(get("/api/v1/issues/" + memberIssue), owner)
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.closeReason").value("REQ_DELETED"));
    }

    private void judgeMatch(String choice, double confidence) {
        when(claudeClient.askJson(anyString(), contains("[짝 1]"), anyMap(), anyLong())).thenReturn("""
                {"matches": [{"pair": 1, "choice": "%s", "confidence": %s}]}
                """.formatted(choice, confidence));
    }

    private ResultActions upload(String text) throws Exception {
        return perform(multipart("/api/v1/projects/" + projectId + "/versions").param("text", text), owner);
    }

    private JsonNode analyze(long versionId) throws Exception {
        return data(perform(post("/api/v1/versions/" + versionId + "/analyze"), owner));
    }

    private ResultActions choose(long matchId, String choice) throws Exception {
        return perform(patch("/api/v1/version-matches/" + matchId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"finalChoice\": \"" + choice + "\"}"), owner);
    }

    private ResultActions acceptAi(long versionId) throws Exception {
        return perform(post("/api/v1/versions/" + versionId + "/matches/accept-ai"), owner);
    }

    private ResultActions complete(long versionId) throws Exception {
        return perform(post("/api/v1/versions/" + versionId + "/matches/complete"), owner);
    }

    private long requirementId(int reqNo) {
        return jdbcTemplate.queryForObject("SELECT requirement_id FROM requirements WHERE project_id = ? AND req_no = ?",
                Long.class, projectId, reqNo);
    }

    private String revisionText(long requirementId, long versionId) {
        return jdbcTemplate.queryForObject(
                "SELECT text FROM requirement_revisions WHERE requirement_id = ? AND document_version_id = ?",
                String.class, requirementId, versionId);
    }

    private long issueOn(long requirementId) {
        long issueId = jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, created_at, updated_at)
                VALUES (?, (SELECT COALESCE(MAX(issue_no), 0) + 1 FROM issues WHERE project_id = ?), '버튼 숨김 기준',
                        'MANUAL', 'PLANNING', 'DISCUSSION', now(), now()) RETURNING issue_id
                """, Long.class, projectId, projectId);
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", issueId, requirementId);
        return issueId;
    }

    private String versionStatus(long versionId) {
        return jdbcTemplate.queryForObject("SELECT status FROM document_versions WHERE document_version_id = ?",
                String.class, versionId);
    }

    private String waitForJob(long jobId) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            String status = jdbcTemplate.queryForObject("SELECT status FROM ai_jobs WHERE ai_job_id = ?", String.class, jobId);
            if ("DONE".equals(status) || "FAILED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return "TIMEOUT";
    }

    private ResultActions perform(AbstractMockHttpServletRequestBuilder<?> request, User user) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(user.getId())));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private static float[] vector(float... head) {
        float[] vector = new float[OpenAiEmbeddingClient.DIMENSIONS];
        System.arraycopy(head, 0, vector, 0, head.length);
        return vector;
    }
}
