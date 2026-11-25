package com.plint.domain.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.ai.service.AiJobRecovery;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

@SpringBootTest
@AutoConfigureMockMvc
class DocumentAnalyzeTest {

    private static final String DOMAIN = "@analyze.test.plint";
    private static final String PLAN = """
            1. 개요
            반찬 픽업 예약 앱이다.
            2. 주문
            결제한 주문은 픽업 2시간 전까지
            앱에서 무료로 취소할 수 있다. 이후에는 취소 버튼을 숨긴다.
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
    private AiJobRecovery aiJobRecovery;

    // 실제 AI는 부르지 않음. 문장 [2] · [3]이 든 조각(2. 주문)에서만 요구사항이 나온다고 둠
    @MockitoBean
    private ClaudeClient claudeClient;

    // 문장마다 1536차원 벡터를 돌려준다고 둠
    @MockitoBean
    private OpenAiEmbeddingClient embeddingClient;

    private User owner;
    private long teamId;
    private long projectId;
    private long versionId;

    // 대표(관리자 기획자)가 팀을 만들고 붙여넣은 글로 v1을 올림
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
        // 충돌 판정 (쌍 묶음) — 위의 추출 응답보다 나중에 둬야 이 답이 쓰임
        when(claudeClient.askJson(anyString(), contains("[쌍 1]"), anyMap(), anyLong())).thenReturn(JUDGE_ANSWER);
        when(embeddingClient.embed(anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> {
                float[] vector = new float[OpenAiEmbeddingClient.DIMENSIONS];
                vector[0] = text.length();
                return vector;
            }).toList();
        });
    }

    private static final String JUDGE_ANSWER = """
            {"judgments": [{"pair": 1, "type": "AMBIGUOUS", "severity": "MEDIUM", "title": "2시간 전 무료 취소 ↔ 취소 버튼 숨김",
              "reason": "2시간이 지난 뒤 취소 버튼만 숨기는지, 취소 자체를 막는지 불분명하다.", "sentences": [2, 3, 99]}]}
            """;

    private static final String ORDER_ANSWER = """
            {"requirements": [
              {"text": "결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다.", "sentences": [2], "fields": ["POLICY"], "priority": "MUST"},
              {"text": "픽업 2시간 전이 지나면 취소 버튼을 숨긴다.", "sentences": [2, 3], "fields": ["UX", "POLICY"], "priority": "SHOULD"},
              {"text": "지어낸 요구사항", "sentences": [99], "fields": ["TECH"], "priority": "COULD"}
            ]}
            """;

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
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 분석을_시작하면_202와_작업을_주고_조각과_문장을_저장한다() throws Exception {
        long jobId = data(analyze(owner, null)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.kind").value("DOC_ANALYZE"))
                .andExpect(jsonPath("$.data.status").value("QUEUED"))).get("jobId").asLong();

        assertThat(waitForJob(jobId)).isEqualTo("DONE");
        assertThat(versionStatus()).isEqualTo("READY");
        assertThat(jdbcTemplate.queryForList(
                "SELECT section_path FROM document_chunks WHERE document_version_id = ? ORDER BY seq", String.class, versionId))
                .containsExactly("반찬앱 > 1. 개요", "반찬앱 > 2. 주문");
        assertThat(jdbcTemplate.queryForList(
                "SELECT text FROM document_sentences WHERE document_version_id = ? ORDER BY seq", String.class, versionId))
                .containsExactly("반찬 픽업 예약 앱이다.",
                        "결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다.",
                        "이후에는 취소 버튼을 숨긴다.");
    }

    @Test
    void 조각마다_AI를_불러_요구사항과_분야_우선순위_추천을_저장한다() throws Exception {
        assertThat(waitForJob(data(analyze(owner, null)).get("jobId").asLong())).isEqualTo("DONE");

        // 문장이 있는 조각마다 1번, 문장 앞에 번호를 붙여 보냄
        verify(claudeClient, times(2)).askJson(anyString(), startsWith("섹션: "), anyMap(), anyLong());
        verify(claudeClient).askJson(anyString(), contains("[1] 반찬 픽업 예약 앱이다."), anyMap(), anyLong());

        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT r.req_no, array_to_string(r.fields, ',') AS fields, r.priority, r.priority_confirmed, r.created_via,
                       rr.section_title, rr.text, rr.start_offset, rr.end_offset
                FROM requirements r JOIN requirement_revisions rr ON rr.requirement_id = r.requirement_id
                WHERE r.project_id = ? AND rr.document_version_id = ? ORDER BY r.req_no
                """, projectId, versionId);
        // 근거 번호가 이 조각에 없는 요구사항은 버림
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("req_no", 1).containsEntry("fields", "POLICY")
                .containsEntry("priority", "MUST").containsEntry("priority_confirmed", false)
                .containsEntry("created_via", "AI").containsEntry("section_title", "2. 주문")
                .containsEntry("text", "결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다.");
        assertThat(rows.get(1)).containsEntry("req_no", 2).containsEntry("fields", "UX,POLICY")
                .containsEntry("priority", "SHOULD");

        // 위치는 근거 문장의 처음부터 끝까지
        Map<String, Object> second = jdbcTemplate.queryForMap("""
                SELECT MIN(start_offset) AS s2, MAX(end_offset) AS e3 FROM document_sentences
                WHERE document_version_id = ? AND seq IN (2, 3)
                """, versionId);
        Map<String, Object> first = jdbcTemplate.queryForMap(
                "SELECT start_offset, end_offset FROM document_sentences WHERE document_version_id = ? AND seq = 2", versionId);
        assertThat(rows.get(0)).containsEntry("start_offset", first.get("start_offset"))
                .containsEntry("end_offset", first.get("end_offset"));
        assertThat(rows.get(1)).containsEntry("start_offset", second.get("s2")).containsEntry("end_offset", second.get("e3"));
    }

    @Test
    void 요구사항_문장_임베딩을_같이_저장한다() throws Exception {
        assertThat(waitForJob(data(analyze(owner, null)).get("jobId").asLong())).isEqualTo("DONE");

        verify(embeddingClient).embed(List.of(
                "결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다.", "픽업 2시간 전이 지나면 취소 버튼을 숨긴다."));
        assertThat(jdbcTemplate.queryForList("""
                SELECT vector_dims(rr.embedding) FROM requirement_revisions rr
                JOIN requirements r ON r.requirement_id = rr.requirement_id
                WHERE r.project_id = ? ORDER BY r.req_no
                """, Integer.class, projectId)).containsExactly(1536, 1536);

        // 두 요구사항의 임베딩이 같은 방향이라 충돌 후보 쌍 하나
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM conflict_candidates WHERE document_version_id = ?", Integer.class, versionId)).isEqualTo(1);
    }

    @Test
    void 충돌_후보_쌍을_판정해_유형_심각도_근거를_저장한다() throws Exception {
        assertThat(waitForJob(data(analyze(owner, null)).get("jobId").asLong())).isEqualTo("DONE");

        // 판정에는 두 요구사항과 근거 원문 문장을 번호와 함께 보냄
        verify(claudeClient).askJson(anyString(), contains("[쌍 1]"), anyMap(), anyLong());
        Map<String, Object> judged = jdbcTemplate.queryForMap("""
                SELECT verdict, severity, reason, array_to_string(evidence_sentences, ',') AS sentences, judged_at
                FROM conflict_candidates WHERE document_version_id = ?
                """, versionId);
        assertThat(judged).containsEntry("verdict", "AMBIGUOUS").containsEntry("severity", "MEDIUM")
                .containsEntry("reason", "2시간이 지난 뒤 취소 버튼만 숨기는지, 취소 자체를 막는지 불분명하다.")
                // 원문에 없는 99번은 버림
                .containsEntry("sentences", "2,3");
        assertThat(judged.get("judged_at")).isNotNull();
    }

    @Test
    void 충돌로_판정한_쌍은_AI_이슈로_만들고_요구사항을_연결한다() throws Exception {
        assertThat(waitForJob(data(analyze(owner, null)).get("jobId").asLong())).isEqualTo("DONE");

        Map<String, Object> issue = jdbcTemplate.queryForMap("""
                SELECT issue_id, issue_no, title, description, summary, source, issue_type, detect_type, severity, status,
                       assignee_id, requester_id, deadline, detected_version_id
                FROM issues WHERE project_id = ?
                """, projectId);
        assertThat(issue).containsEntry("issue_no", 1)
                .containsEntry("title", "2시간 전 무료 취소 ↔ 취소 버튼 숨김")
                .containsEntry("description", "2시간이 지난 뒤 취소 버튼만 숨기는지, 취소 자체를 막는지 불분명하다.")
                .containsEntry("summary", "2시간이 지난 뒤 취소 버튼만 숨기는지, 취소 자체를 막는지 불분명하다.")
                .containsEntry("source", "AI")
                // 두 요구사항 분야가 정책 · 화면이라 정책
                .containsEntry("issue_type", "POLICY")
                .containsEntry("detect_type", "AMBIGUOUS")
                .containsEntry("severity", "MEDIUM")
                .containsEntry("status", "DISCUSSION")
                // 팀의 관리자 기획자는 대표 한 명
                .containsEntry("assignee_id", owner.getId())
                .containsEntry("requester_id", null)
                .containsEntry("deadline", null)
                .containsEntry("detected_version_id", versionId);

        long issueId = ((Number) issue.get("issue_id")).longValue();
        assertThat(jdbcTemplate.queryForList("""
                SELECT r.req_no FROM issue_requirements ir JOIN requirements r ON r.requirement_id = ir.requirement_id
                WHERE ir.issue_id = ? ORDER BY r.req_no
                """, Integer.class, issueId)).containsExactly(1, 2);
        assertThat(jdbcTemplate.queryForObject("SELECT issue_id FROM conflict_candidates WHERE document_version_id = ?",
                Long.class, versionId)).isEqualTo(issueId);
    }

    @Test
    void 분석이_끝나면_진행률은_100이고_버전_상세에_분석_작업을_준다() throws Exception {
        long jobId = data(analyze(owner, null)).get("jobId").asLong();
        assertThat(waitForJob(jobId)).isEqualTo("DONE");

        mockMvc.perform(get("/api/v1/ai-jobs/" + jobId).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.progress").value(100));
        mockMvc.perform(get("/api/v1/versions/" + versionId).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.analysisJobId").value(jobId));
    }

    @Test
    void 분석이_실패해도_멈춘_곳까지의_진행률이_남는다() throws Exception {
        when(claudeClient.askJson(anyString(), contains("[쌍 1]"), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"));

        long jobId = data(analyze(owner, null)).get("jobId").asLong();

        assertThat(waitForJob(jobId)).isEqualTo("FAILED");
        // 요구사항 추출 · 임베딩까지 끝나고 충돌 판정에서 멈춤
        assertThat(jdbcTemplate.queryForObject("SELECT progress FROM ai_jobs WHERE ai_job_id = ?", Integer.class, jobId))
                .isBetween(60, 99);
    }

    @Test
    void 충돌이_아니라고_판정한_쌍은_이슈를_만들지_않는다() throws Exception {
        when(claudeClient.askJson(anyString(), contains("[쌍 1]"), anyMap(), anyLong())).thenReturn("""
                {"judgments": [{"pair": 1, "type": "NONE", "severity": "NONE", "title": "", "reason": "", "sentences": []}]}
                """);

        assertThat(waitForJob(data(analyze(owner, null)).get("jobId").asLong())).isEqualTo("DONE");

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM issues WHERE project_id = ?", Integer.class, projectId))
                .isZero();
    }

    @Test
    void 충돌_판정_호출이_실패하면_작업을_실패로_둔다() throws Exception {
        when(claudeClient.askJson(anyString(), contains("[쌍 1]"), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"));

        long jobId = data(analyze(owner, null)).get("jobId").asLong();

        assertThat(waitForJob(jobId)).isEqualTo("FAILED");
        assertThat(versionStatus()).isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject("SELECT error_message FROM ai_jobs WHERE ai_job_id = ?", String.class, jobId))
                .isEqualTo("충돌을 판정하는 중 문제가 생겼습니다. 다시 시도해 주세요.");
    }

    @Test
    void 임베딩이_실패하면_요구사항을_저장하지_않고_작업을_실패로_둔다() throws Exception {
        when(embeddingClient.embed(any())).thenThrow(new AiCallException("임베딩 호출 실패"));

        long jobId = data(analyze(owner, null)).get("jobId").asLong();

        assertThat(waitForJob(jobId)).isEqualTo("FAILED");
        assertThat(versionStatus()).isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject("SELECT error_message FROM ai_jobs WHERE ai_job_id = ?", String.class, jobId))
                .isEqualTo("요구사항을 비교할 준비를 하는 중 문제가 생겼습니다. 다시 시도해 주세요.");
        assertThat(requirementCount()).isZero();
    }

    @Test
    void AI_호출이_실패하면_작업과_버전을_실패로_두고_다시_시도하면_중복_없이_저장한다() throws Exception {
        when(claudeClient.askJson(anyString(), contains("[2] "), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"));

        long failed = data(analyze(owner, null)).get("jobId").asLong();

        assertThat(waitForJob(failed)).isEqualTo("FAILED");
        assertThat(versionStatus()).isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject("SELECT error_message FROM ai_jobs WHERE ai_job_id = ?", String.class, failed))
                .isEqualTo("요구사항을 뽑는 중 문제가 생겼습니다. 다시 시도해 주세요.");
        assertThat(requirementCount()).isZero();

        when(claudeClient.askJson(anyString(), contains("[2] "), anyMap(), anyLong())).thenReturn(ORDER_ANSWER);
        long retried = data(analyze(owner, null).andExpect(status().isAccepted())).get("jobId").asLong();

        assertThat(waitForJob(retried)).isEqualTo("DONE");
        assertThat(versionStatus()).isEqualTo("READY");
        assertThat(jdbcTemplate.queryForList("SELECT req_no FROM requirements WHERE project_id = ? ORDER BY req_no",
                Integer.class, projectId)).containsExactly(1, 2);
    }

    @Test
    void 분석을_마친_버전은_다시_시작할_수_없다() throws Exception {
        waitForJob(data(analyze(owner, null)).get("jobId").asLong());

        analyze(owner, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_ALREADY_ANALYZED"));
    }

    @Test
    void 진행_중이면_409() throws Exception {
        jdbcTemplate.update("UPDATE document_versions SET status = 'ANALYZING' WHERE document_version_id = ?", versionId);

        analyze(owner, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_409_ALREADY_RUNNING"));
    }

    @Test
    void 추출_확인이_남으면_force_없이는_409() throws Exception {
        jdbcTemplate.update("UPDATE document_versions SET status = 'CHECKING' WHERE document_version_id = ?", versionId);

        analyze(owner, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_EXTRACTION_REMAINING"));
        long jobId = data(analyze(owner, "{\"force\": true}").andExpect(status().isAccepted())).get("jobId").asLong();
        assertThat(waitForJob(jobId)).isEqualTo("DONE");
    }

    @Test
    void 최신_버전만_분석한다() throws Exception {
        jdbcTemplate.update("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, 1, 1, 'PASTE', '{"type": "doc", "content": []}', 'EXTRACTED', ?, now())
                """, projectId, owner.getId());

        analyze(owner, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_LATEST_VERSION"));
    }

    @Test
    void 관리자_기획자만_시작한다() throws Exception {
        User developer = user("dev", "개발 관리자");
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, true, false, 'ACTIVE', now(), now()) RETURNING team_member_id
                """, Long.class, teamId, developer.getId());
        jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, 'BACKEND')", memberId);

        analyze(developer, null).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/versions/999999999/analyze").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOC_404_VERSION_NOT_FOUND"));
    }

    @Test
    void 서버가_켜질_때_멈춘_작업과_버전을_실패로_바꿔_다시_시작할_수_있다() throws Exception {
        jdbcTemplate.update("UPDATE document_versions SET status = 'ANALYZING' WHERE document_version_id = ?", versionId);
        // 서버가 켜지기 전에 만든 작업
        long jobId = jdbcTemplate.queryForObject("""
                INSERT INTO ai_jobs (project_id, kind, target_id, status, created_at)
                VALUES (?, 'DOC_ANALYZE', ?, 'RUNNING', '2000-01-01') RETURNING ai_job_id
                """, Long.class, projectId, versionId);

        aiJobRecovery.failInterruptedJobs();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM ai_jobs WHERE ai_job_id = ?", String.class, jobId))
                .isEqualTo("FAILED");
        assertThat(versionStatus()).isEqualTo("FAILED");
        long retried = data(analyze(owner, null).andExpect(status().isAccepted())).get("jobId").asLong();
        assertThat(waitForJob(retried)).isEqualTo("DONE");
    }

    @Test
    void 서버가_켜진_뒤에_만든_작업은_정리하지_않는다() {
        long jobId = jdbcTemplate.queryForObject("""
                INSERT INTO ai_jobs (project_id, kind, target_id, status, created_at)
                VALUES (?, 'DOC_ANALYZE', ?, 'RUNNING', now()) RETURNING ai_job_id
                """, Long.class, projectId, versionId);

        aiJobRecovery.failInterruptedJobs();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM ai_jobs WHERE ai_job_id = ?", String.class, jobId))
                .isEqualTo("RUNNING");
    }

    // 비동기 작업이 끝날 때까지 최대 5초 기다림
    private String waitForJob(long jobId) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            String status = jdbcTemplate.queryForObject("SELECT status FROM ai_jobs WHERE ai_job_id = ?", String.class, jobId);
            if ("DONE".equals(status) || "FAILED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return "TIMEOUT";
    }

    private int requirementCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM requirements WHERE project_id = ?", Integer.class, projectId);
    }

    private String versionStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM document_versions WHERE document_version_id = ?",
                String.class, versionId);
    }

    private ResultActions analyze(User user, String body) throws Exception {
        var request = post("/api/v1/versions/" + versionId + "/analyze").header(HttpHeaders.AUTHORIZATION, bearer(user));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request);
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
