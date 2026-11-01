package com.plint.domain.document;

import static org.assertj.core.api.Assertions.assertThat;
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

import com.plint.domain.ai.service.AiJobRecovery;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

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
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String versions = "SELECT document_version_id FROM document_versions WHERE project_id IN (" + projects + ")";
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
