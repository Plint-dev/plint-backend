package com.plint.domain.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

import com.plint.domain.requirement.repository.RequirementWriteRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * PR 목록 · 직접 연결 · 끊기 (TSK-15 ~ 17). 임베딩은 목 (PR 문장이 늘 R-01과 같은 방향)
 * PR #38은 T-08에 자동 연결, #41은 연결 안 됨. R-01에 열린 태스크 T-14가 있음
 */
@SpringBootTest
@AutoConfigureMockMvc
class PullRequestApiTest {

    private static final String DOMAIN = "@pullrequest.test.plint";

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
    private OpenAiEmbeddingClient embeddingClient;

    private User owner;
    private User developer;
    private long teamId;
    private long projectId;
    private long t8;
    private long t14;
    private long pr38;
    private long pr41;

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
                .param("text", "1. 결제")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))));
        projectId = created.get("projectId").asLong();
        long v1 = created.get("versionId").asLong();
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY' WHERE document_version_id = ?", v1);
        developer = member("dev", "박도현", "FRONTEND");

        long r1 = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                VALUES (?, 1, '{UX}', 'MUST', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, embedding,
                                                   created_at)
                VALUES (?, ?, '1. 결제', '결제 화면에 안내 문구를 보여 준다.', CAST(? AS vector), now())
                """, r1, v1, RequirementWriteRepository.vectorLiteral(vector()));
        t8 = task(8, null, "가입 폼", "IN_PROGRESS");
        t14 = task(14, r1, "결제 화면 UI", "TODO");
        task(15, r1, "결제 화면 QA", "DONE");

        long repoId = jdbcTemplate.queryForObject("""
                INSERT INTO github_repos (project_id, owner, name, access_token_enc, webhook_secret_enc, webhook_status,
                                          created_at)
                VALUES (?, 'GroceryLab', 'shop', 'enc', 'enc', 'OK', now()) RETURNING github_repo_id
                """, Long.class, projectId);
        pr38 = pr(repoId, 38, "T-08 가입 폼 레이아웃", "feature/T-08-form", "MERGED", "2026-11-01 10:00+09");
        pr41 = pr(repoId, 41, "결제 화면 문구 수정", "fix/payment-copy", "OPEN", "2026-11-02 10:00+09");
        jdbcTemplate.update("INSERT INTO task_pull_requests (task_id, pull_request_id, link_type) VALUES (?, ?, 'AUTO')",
                t8, pr38);
        when(embeddingClient.embed(anyList())).thenAnswer(call -> ((List<?>) call.getArgument(0)).stream()
                .map(text -> vector()).toList());
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String requirements = "SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + ")";
            jdbcTemplate.update("DELETE FROM pull_requests WHERE github_repo_id IN "
                    + "(SELECT github_repo_id FROM github_repos WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM github_repos WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (" + projects + ")");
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
    void PR_목록은_최근_것부터이고_연결_안_된_PR에_태스크를_추천한다() throws Exception {
        list("").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].number").value(41))
                .andExpect(jsonPath("$.data[0].linked").value(false))
                .andExpect(jsonPath("$.data[0].branch").value("fix/payment-copy"))
                .andExpect(jsonPath("$.data[0].suggestedTask.taskId").value(t14))
                .andExpect(jsonPath("$.data[0].suggestedTask.label").value("T-14"))
                .andExpect(jsonPath("$.data[1].number").value(38))
                .andExpect(jsonPath("$.data[1].linked").value(true))
                .andExpect(jsonPath("$.data[1].suggestedTask").doesNotExist());
        list("?unlinked=true").andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].prId").value(pr41));
        list("?state=MERGED").andExpect(jsonPath("$.data[0].prId").value(pr38));
        list("?state=DRAFT").andExpect(status().isBadRequest());

        // 임베딩이 실패해도 목록은 보여 줌
        when(embeddingClient.embed(anyList())).thenThrow(new RuntimeException("down"));
        list("?unlinked=true").andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].suggestedTask").doesNotExist());

        mockMvc.perform(get("/api/v1/projects/" + projectId + "/pull-requests")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(status().isForbidden());
        jdbcTemplate.update("UPDATE github_repos SET disconnected_at = now() WHERE project_id = ?", projectId);
        list("").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("GITHUB_404_NOT_CONNECTED"));
    }

    @Test
    void PR을_직접_연결하고_끊는다() throws Exception {
        link(t14, pr41).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.linkType").value("MANUAL"))
                .andExpect(jsonPath("$.data.prId").value(pr41));
        link(t14, pr41).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_409_PR_ALREADY_LINKED"));
        link(t14, 999999999L).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GITHUB_404_PR_NOT_FOUND"));
        assertThat(jdbcTemplate.queryForObject("SELECT link_type FROM task_pull_requests WHERE task_id = ? "
                + "AND pull_request_id = ?", String.class, t14, pr41)).isEqualTo("MANUAL");

        unlink(t8, pr38).andExpect(status().isOk());
        unlink(t8, pr38).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_404_PR_LINK_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/tasks/" + t14 + "/pull-requests")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"prId\": " + pr38 + "}"))
                .andExpect(status().isForbidden());
    }

    private ResultActions list(String query) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/" + projectId + "/pull-requests" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer(developer)));
    }

    private ResultActions link(long taskId, long prId) throws Exception {
        return mockMvc.perform(post("/api/v1/tasks/" + taskId + "/pull-requests")
                .header(HttpHeaders.AUTHORIZATION, bearer(developer))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"prId\": " + prId + "}"));
    }

    private ResultActions unlink(long taskId, long prId) throws Exception {
        return mockMvc.perform(delete("/api/v1/tasks/" + taskId + "/pull-requests/" + prId)
                .header(HttpHeaders.AUTHORIZATION, bearer(developer)));
    }

    private long pr(long repoId, int number, String title, String branch, String state, String updatedAt) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO pull_requests (github_repo_id, number, title, branch, author_login, state, url, updated_at)
                VALUES (?, ?, ?, ?, 'dohyun', ?, 'https://github.com/GroceryLab/shop/pull/' || ?, CAST(? AS timestamptz))
                RETURNING pull_request_id
                """, Long.class, repoId, number, title, branch, state, number, updatedAt);
    }

    private long task(int taskNo, Long requirementId, String title, String status) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO tasks (project_id, task_no, requirement_id, title, status, created_via, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'AI', now(), now()) RETURNING task_id
                """, Long.class, projectId, taskNo, requirementId, title, status);
    }

    private static float[] vector() {
        float[] vector = new float[OpenAiEmbeddingClient.DIMENSIONS];
        vector[0] = 1f;
        return vector;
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
