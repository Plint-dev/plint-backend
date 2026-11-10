package com.plint.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.task.TaskRejectedException;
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
import com.plint.global.config.AsyncConfig;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * AI 작업 실행기 대기열이 꽉 차 작업이 거부되면 QUEUED에 멈추지 않고 바로 실패 → 다시 시도할 수 있음
 */
@SpringBootTest
@AutoConfigureMockMvc
class AiJobRejectTest {

    private static final String DOMAIN = "@reject.test.plint";
    private static final String REJECTED = "작업이 많아 지금 처리하지 못했습니다. 잠시 뒤 다시 시도해 주세요.";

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

    // 대기열이 꽉 찬 실행기
    @MockitoBean(name = AsyncConfig.AI_EXECUTOR)
    private Executor aiExecutor;

    private User owner;
    private long projectId;
    private long versionId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        doThrow(new TaskRejectedException("대기열 꽉 참")).when(aiExecutor).execute(any());
        owner = userRepository.save(User.createWithEmail("owner" + DOMAIN, "hash", "한서윤"));
        owner.verifyEmail(LocalDateTime.now());
        userRepository.save(owner);
        long teamId = data(mockMvc.perform(post("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"))).get("teamId").asLong();
        JsonNode created = data(mockMvc.perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .param("name", "반찬앱")
                .param("text", "1. 주문\n주문은 픽업 2시간 전까지 취소할 수 있다.")
                .header(HttpHeaders.AUTHORIZATION, bearer())));
        projectId = created.get("projectId").asLong();
        versionId = created.get("versionId").asLong();
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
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
    void 기획서_분석이_거부되면_작업과_버전을_실패로_바꾸고_다시_시도할_수_있다() throws Exception {
        long jobId = data(mockMvc.perform(post("/api/v1/versions/" + versionId + "/analyze")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isAccepted())).get("jobId").asLong();

        assertThat(job(jobId)).containsEntry("status", "FAILED").containsEntry("error_message", REJECTED);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM document_versions WHERE document_version_id = ?",
                String.class, versionId)).isEqualTo("FAILED");

        retry(jobId).andExpect(status().isAccepted());
    }

    @Test
    void 참고_선택지가_거부되면_실패를_보여주고_다시_시도할_수_있다() throws Exception {
        long issueId = jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, requester_id,
                                    created_at, updated_at)
                VALUES (?, 1, '취소 시간', 'MANUAL', 'POLICY', 'DISCUSSION', ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, owner.getId());

        long jobId = data(mockMvc.perform(get("/api/v1/issues/" + issueId + "/options")
                .header(HttpHeaders.AUTHORIZATION, bearer()))).get("jobId").asLong();

        assertThat(job(jobId)).containsEntry("status", "FAILED").containsEntry("error_message", REJECTED);
        mockMvc.perform(get("/api/v1/issues/" + issueId + "/options").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.jobId").value(jobId));
        retry(jobId).andExpect(status().isAccepted());
    }

    private ResultActions retry(long jobId) throws Exception {
        return mockMvc.perform(post("/api/v1/ai-jobs/" + jobId + "/retry").header(HttpHeaders.AUTHORIZATION, bearer()));
    }

    private Map<String, Object> job(long jobId) {
        return jdbcTemplate.queryForMap("SELECT status, error_message FROM ai_jobs WHERE ai_job_id = ?", jobId);
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private String bearer() {
        return "Bearer " + jwtTokenProvider.createAccessToken(owner.getId());
    }
}
