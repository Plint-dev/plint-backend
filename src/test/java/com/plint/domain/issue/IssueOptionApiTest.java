package com.plint.domain.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * AI 참고 선택지 조회 (ISS-05) · 선택지 작업 다시 시도 (DOC-09). AI는 가짜로
 */
@SpringBootTest
@AutoConfigureMockMvc
class IssueOptionApiTest {

    private static final String DOMAIN = "@options.test.plint";

    private static final String ANSWER = """
            {"perspectives": [
              {"view": "UX", "position": "가입이 길어지면 이탈이 늘어요", "risk": "가입 완료율 하락"},
              {"view": "SECURITY", "position": "가입 때 본인 확인이 필요해요", "risk": "도용 계정 생성"},
              {"view": "UX", "position": "같은 관점 두 번", "risk": "버림"}
            ],
             "options": [
              {"title": "가입 때 2단계 인증 유지, 목표를 60초로", "pros": ["보안 수준 유지"], "cons": ["가입 이탈이 늘 수 있어요"]},
              {"title": "2단계 인증은 결제할 때만", "pros": ["30초 목표 지킴", "가입 화면이 짧아져요"], "cons": ["가입 직후 보안이 약해져요"]}
            ]}
            """;

    // 관점이 없어 쓸 수 없는 답
    private static final String NO_PERSPECTIVE = """
            {"perspectives": [], "options": [
              {"title": "가", "pros": ["좋음"], "cons": ["나쁨"]}, {"title": "나", "pros": ["좋음"], "cons": ["나쁨"]}]}
            """;

    // 선택지가 하나뿐이라 쓸 수 없는 답
    private static final String ONE_OPTION = """
            {"perspectives": [], "options": [{"title": "하나뿐", "pros": ["좋음"], "cons": ["나쁨"]}]}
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

    @MockitoBean
    private ClaudeClient claudeClient;

    @MockitoBean
    private OpenAiEmbeddingClient embeddingClient;

    private User owner;
    private User member;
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
                .param("text", "1. 회원\n가입은 30초 안에 끝난다.")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)))).get("projectId").asLong();
        member = user("member", "오지수");
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, false, false, 'ACTIVE', now(), now())
                """, teamId, member.getId());
        issueId = issue(1, "가입 30초 이내 ↔ 2단계 인증 필수", "DISCUSSION");
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            waitForRunningJobs(projects);
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM decision_changes WHERE decision_id IN (SELECT decision_id FROM decisions "
                    + "WHERE issue_id IN (SELECT issue_id FROM issues WHERE project_id IN (" + projects + ")))");
            jdbcTemplate.update("DELETE FROM decisions WHERE issue_id IN (SELECT issue_id FROM issues WHERE project_id IN ("
                    + projects + "))");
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

    @Test
    void 처음_열면_만들기_시작하고_다_만들면_저장한_것을_돌려준다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn(ANSWER);

        long jobId = data(options(member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("GENERATING"))
                .andExpect(jsonPath("$.data.items.length()").value(0))).get("jobId").asLong();
        assertThat(waitForJob(jobId)).isEqualTo("DONE");

        options(owner)
                .andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.jobId").doesNotExist())
                .andExpect(jsonPath("$.data.perspectives[*].view", contains("UX", "SECURITY")))
                .andExpect(jsonPath("$.data.perspectives[0].risk").value("가입 완료율 하락"))
                .andExpect(jsonPath("$.data.items[*].order", contains("A", "B")))
                .andExpect(jsonPath("$.data.items[1].title").value("2단계 인증은 결제할 때만"))
                .andExpect(jsonPath("$.data.items[1].pros", contains("30초 목표 지킴", "가입 화면이 짧아져요")))
                .andExpect(jsonPath("$.data.items[1].cons", contains("가입 직후 보안이 약해져요")))
                .andExpect(jsonPath("$.data.items[0].optionId").isNumber());

        // 다음부터는 저장한 것을 바로 돌려주고 AI를 다시 부르지 않음
        options(member).andExpect(jsonPath("$.data.status").value("READY"));
        verify(claudeClient, times(1)).askJson(anyString(), anyString(), anyMap(), anyLong());
        assertThat(jobCount()).isEqualTo(1);
    }

    @Test
    void 여러_명이_동시에_처음_열어도_작업은_하나만_만든다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenAnswer(invocation -> {
            Thread.sleep(300);
            return ANSWER;
        });

        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            List<Callable<String>> calls = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                User user = i % 2 == 0 ? owner : member;
                calls.add(() -> data(options(user)).get("status").asString());
            }
            List<String> statuses = new ArrayList<>();
            for (Future<String> future : pool.invokeAll(calls)) {
                statuses.add(future.get());
            }
            assertThat(statuses).allMatch(status -> status.equals("GENERATING") || status.equals("READY"));
        } finally {
            pool.shutdown();
        }

        assertThat(jobCount()).isEqualTo(1);
        long jobId = jdbcTemplate.queryForObject("SELECT ai_job_id FROM ai_jobs WHERE target_id = ? AND kind = 'ISSUE_OPTIONS'",
                Long.class, issueId);
        assertThat(waitForJob(jobId)).isEqualTo("DONE");
        verify(claudeClient, times(1)).askJson(anyString(), anyString(), anyMap(), anyLong());
    }

    @Test
    void 실패하면_FAILED와_작업_ID를_주고_다시_시도하면_만든다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"))
                .thenReturn(ANSWER);

        long failed = data(options(member)).get("jobId").asLong();
        assertThat(waitForJob(failed)).isEqualTo("FAILED");
        options(member)
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.jobId").value(failed))
                .andExpect(jsonPath("$.data.items.length()").value(0));
        mockMvc.perform(get("/api/v1/ai-jobs/" + failed).header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(jsonPath("$.data.kind").value("ISSUE_OPTIONS"))
                .andExpect(jsonPath("$.data.errorMessage").value("참고 선택지를 만드는 중 문제가 생겼습니다. 다시 시도해 주세요."));

        // 다시 시도는 팀 멤버 누구나
        long retried = data(retry(member, failed)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.kind").value("ISSUE_OPTIONS"))).get("jobId").asLong();
        assertThat(waitForJob(retried)).isEqualTo("DONE");
        options(member).andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.items.length()").value(2));

        // 만든 뒤에는 예전 실패 작업을 다시 시도할 수 없음
        retry(member, failed).andExpect(status().isConflict());
    }

    @Test
    void 모양이_틀린_답은_한_번_더_묻고_그래도_틀리면_실패한다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong()))
                .thenReturn(ONE_OPTION)
                .thenReturn(ANSWER);
        long jobId = data(options(member)).get("jobId").asLong();
        assertThat(waitForJob(jobId)).isEqualTo("DONE");
        options(member).andExpect(jsonPath("$.data.items.length()").value(2));
        verify(claudeClient, times(2)).askJson(anyString(), anyString(), anyMap(), anyLong());

        long other = issue(2, "환불 기한 7일 ↔ 14일", "DISCUSSION");
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong()))
                .thenReturn(ONE_OPTION)
                .thenReturn(NO_PERSPECTIVE);
        long failed = data(options(member, other)).get("jobId").asLong();
        assertThat(waitForJob(failed)).isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM issue_options WHERE issue_id = ?", Integer.class, other))
                .isZero();
    }

    @Test
    void 실패한_뒤_결정된_이슈는_다시_시도할_수_없으니_실패를_보여주지_않는다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"));
        long failed = data(options(member)).get("jobId").asLong();
        assertThat(waitForJob(failed)).isEqualTo("FAILED");

        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", issueId);
        options(member)
                .andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.jobId").doesNotExist())
                .andExpect(jsonPath("$.data.items.length()").value(0));
        retry(member, failed)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_ALREADY_DECIDED"));
    }

    @Test
    void 결정된_이슈는_새로_만들지_않는다() throws Exception {
        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", issueId);

        options(member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.perspectives.length()").value(0));
        assertThat(jobCount()).isZero();
        verify(claudeClient, never()).askJson(anyString(), anyString(), anyMap(), anyLong());
    }

    @Test
    void 걸린_요구사항과_같은_요구사항의_예전_결정_이유를_AI에게_보낸다() throws Exception {
        long versionId = jdbcTemplate.queryForObject("SELECT document_version_id FROM document_versions WHERE project_id = ?",
                Long.class, projectId);
        // 요구사항은 분석이 끝난 버전에만 있음
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY' WHERE document_version_id = ?", versionId);
        long requirementId = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority_confirmed, created_via, created_at)
                VALUES (?, 3, '{POLICY}', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset, end_offset, created_at)
                VALUES (?, ?, '1. 회원', '가입은 30초 안에 끝난다.', 6, 20, now())
                """, requirementId, versionId);
        long past = issue(2, "가입 단계 줄이기", "APPROVED");
        for (long id : List.of(issueId, past)) {
            jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", id, requirementId);
        }
        jdbcTemplate.update("""
                INSERT INTO decisions (issue_id, result, reason, decided_by, decided_at)
                VALUES (?, 'APPROVED', '1차 오픈 목표는 가입 이탈 줄이기라서', ?, ?)
                """, past, owner.getId(), LocalDateTime.now());
        jdbcTemplate.update("UPDATE issues SET summary = '빠른 가입과 2단계 인증 필수가 함께 성립하기 어려워요' WHERE issue_id = ?",
                issueId);
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn(ANSWER);

        long jobId = data(options(member)).get("jobId").asLong();
        assertThat(waitForJob(jobId)).isEqualTo("DONE");

        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        verify(claudeClient).askJson(anyString(), user.capture(), anyMap(), eq(2_000L));
        assertThat(user.getValue())
                .contains("I-01 가입 30초 이내 ↔ 2단계 인증 필수")
                .contains("쟁점 요약: 빠른 가입과 2단계 인증 필수가 함께 성립하기 어려워요")
                .contains("R-03 가입은 30초 안에 끝난다.")
                .contains("I-02 가입 단계 줄이기 (승인): 1차 오픈 목표는 가입 이탈 줄이기라서");
    }

    @Test
    void 팀_밖에서는_볼_수_없고_없는_이슈는_404() throws Exception {
        options(user("outsider", "외부인")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/issues/999999999/options").header(HttpHeaders.AUTHORIZATION, bearer(member)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ISSUE_404_NOT_FOUND"));
        assertThat(jobCount()).isZero();
    }

    private long issue(int issueNo, String title, String status) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, created_at, updated_at)
                VALUES (?, ?, ?, 'AI', 'POLICY', ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, issueNo, title, status);
    }

    private ResultActions options(User user) throws Exception {
        return options(user, issueId);
    }

    private ResultActions options(User user, long issue) throws Exception {
        return mockMvc.perform(get("/api/v1/issues/" + issue + "/options").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions retry(User user, long jobId) throws Exception {
        return mockMvc.perform(post("/api/v1/ai-jobs/" + jobId + "/retry").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private int jobCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai_jobs WHERE project_id = ? AND kind = 'ISSUE_OPTIONS'",
                Integer.class, projectId);
    }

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

    // 정리하기 전에 비동기 작업이 끝나야 지울 수 있음
    private void waitForRunningJobs(String projects) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            Integer running = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai_jobs WHERE project_id IN (" + projects
                    + ") AND status IN ('QUEUED', 'RUNNING')", Integer.class);
            if (running == null || running == 0) {
                return;
            }
            Thread.sleep(100);
        }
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
