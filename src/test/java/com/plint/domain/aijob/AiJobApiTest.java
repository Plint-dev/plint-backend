package com.plint.domain.aijob;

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

@SpringBootTest
@AutoConfigureMockMvc
class AiJobApiTest {

    private static final String DOMAIN = "@aijob.test.plint";
    private static final String PLAN = """
            1. 주문
            결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다.
            """;
    private static final String ANSWER = """
            {"requirements": [{"text": "결제한 주문은 픽업 2시간 전까지 취소할 수 있다.", "sentences": [1], "fields": ["POLICY"], "priority": "MUST"}]}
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
    private long teamId;
    private long versionId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(mockMvc.perform(post("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"))).get("teamId").asLong();
        versionId = data(mockMvc.perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .param("name", "반찬앱")
                .param("text", PLAN)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)))).get("versionId").asLong();

        when(claudeClient.askJson(anyString(), contains("[1] "), anyMap(), anyLong())).thenReturn(ANSWER);
        when(embeddingClient.embed(anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> new float[OpenAiEmbeddingClient.DIMENSIONS]).toList();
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

    @Test
    void 팀_멤버는_작업_상태를_본다() throws Exception {
        long jobId = analyze();
        waitForJob(jobId);

        getJob(owner, jobId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value(jobId))
                .andExpect(jsonPath("$.data.kind").value("DOC_ANALYZE"))
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.targetId").value(versionId))
                .andExpect(jsonPath("$.data.errorMessage").doesNotExist())
                .andExpect(jsonPath("$.data.finishedAt").isNotEmpty());

        // 기획 직무가 아닌 일반 멤버도 진행 상태는 볼 수 있음
        getJob(member("dev", "BACKEND", false), jobId).andExpect(status().isOk());
    }

    @Test
    void 실패한_작업은_실패_사유와_함께_보인다() throws Exception {
        when(claudeClient.askJson(anyString(), contains("[1] "), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"));
        long jobId = analyze();
        waitForJob(jobId);

        getJob(owner, jobId)
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.errorMessage").value("요구사항을 뽑는 중 문제가 생겼습니다. 다시 시도해 주세요."));
    }

    @Test
    void 팀_밖이면_403_없는_작업이면_404() throws Exception {
        long jobId = analyze();
        waitForJob(jobId); // 정리하기 전에 비동기 작업이 끝나야 함
        User outsider = user("outsider", "외부인");

        getJob(outsider, jobId).andExpect(status().isForbidden());
        getJob(owner, 999999999L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AI_404_JOB_NOT_FOUND"));
    }

    @Test
    void 실패한_분석을_다시_시도하면_새_작업으로_끝까지_진행한다() throws Exception {
        when(claudeClient.askJson(anyString(), contains("[1] "), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"))
                .thenReturn(ANSWER);
        long failed = analyze();
        assertThat(waitForJob(failed)).isEqualTo("FAILED");

        long retried = data(retry(owner, failed)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.kind").value("DOC_ANALYZE"))
                .andExpect(jsonPath("$.data.status").value("QUEUED"))).get("jobId").asLong();

        assertThat(retried).isNotEqualTo(failed);
        assertThat(waitForJob(retried)).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM document_versions WHERE document_version_id = ?",
                String.class, versionId)).isEqualTo("READY");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM requirement_revisions WHERE document_version_id = ?",
                Integer.class, versionId)).isEqualTo(1);
    }

    @Test
    void 실패하지_않은_작업은_다시_시도할_수_없다() throws Exception {
        long jobId = analyze();
        waitForJob(jobId);

        retry(owner, jobId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_409_NOT_FAILED"));
    }

    @Test
    void 다시_시도는_분석을_시작할_수_있는_관리자_기획자만() throws Exception {
        when(claudeClient.askJson(anyString(), contains("[1] "), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"));
        long failed = analyze();
        waitForJob(failed);

        retry(member("dev", "BACKEND", true), failed).andExpect(status().isForbidden());
        retry(user("outsider", "외부인"), failed).andExpect(status().isForbidden());
        retry(owner, 999999999L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AI_404_JOB_NOT_FOUND"));
    }

    private long analyze() throws Exception {
        return data(mockMvc.perform(post("/api/v1/versions/" + versionId + "/analyze")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)))).get("jobId").asLong();
    }

    private ResultActions getJob(User user, long jobId) throws Exception {
        return mockMvc.perform(get("/api/v1/ai-jobs/" + jobId).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions retry(User user, long jobId) throws Exception {
        return mockMvc.perform(post("/api/v1/ai-jobs/" + jobId + "/retry").header(HttpHeaders.AUTHORIZATION, bearer(user)));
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
