package com.plint.domain.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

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
import com.plint.infra.github.TokenCipher;

/**
 * GitHub 웹훅 수신 (TSK-18). 저장소 GroceryLab/shop이 연결돼 있고 T-08 · T-08-1 · T-09 태스크가 있음
 */
@SpringBootTest(properties = "github.repo.token-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
@AutoConfigureMockMvc
class GithubWebhookApiTest {

    private static final String DOMAIN = "@githubhook.test.plint";
    private static final String SECRET = "test-webhook-secret";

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
    private TokenCipher tokenCipher;

    private long projectId;
    private long repoId;
    private long t8;
    private long t81;
    private long t9;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        User owner = user("owner", "한서윤");
        long teamId = data(mockMvc.perform(post("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"))).get("teamId").asLong();
        projectId = data(mockMvc.perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .param("name", "반찬앱")
                .param("text", "1. 주문")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)))).get("projectId").asLong();
        repoId = jdbcTemplate.queryForObject("""
                INSERT INTO github_repos (project_id, owner, name, access_token_enc, webhook_secret_enc, webhook_status,
                                          created_at)
                VALUES (?, 'GroceryLab', 'shop', ?, ?, 'OK', now()) RETURNING github_repo_id
                """, Long.class, projectId, tokenCipher.encrypt("ghp"), tokenCipher.encrypt(SECRET));
        t8 = task(8, null, null);
        t81 = task(8, 1, t8);
        t9 = task(9, null, null);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM pull_requests WHERE github_repo_id IN "
                    + "(SELECT github_repo_id FROM github_repos WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM github_repos WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (" + projects + ") AND parent_id IS NOT NULL");
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (" + projects + ")");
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
    void PR_이벤트로_상태를_반영하고_T번호로_태스크에_자동_연결한다() throws Exception {
        send("pull_request", pr("opened", "open", false, null)).andExpect(status().isOk());
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT pull_request_id, title, branch, author_login, state FROM pull_requests WHERE github_repo_id = ?",
                repoId);
        assertThat(row).containsEntry("state", "OPEN").containsEntry("branch", "feature/T-08-1-form")
                .containsEntry("author_login", "dohyun");
        long prId = (Long) row.get("pull_request_id");
        assertThat(links(prId)).containsExactlyInAnyOrder(t8 + ":AUTO", t81 + ":AUTO");

        // 직접 연결은 자동 연결로 바뀌지 않음
        jdbcTemplate.update("INSERT INTO task_pull_requests (task_id, pull_request_id, link_type) VALUES (?, ?, 'MANUAL')",
                t9, prId);
        send("pull_request_review", Map.of("action", "submitted", "review", Map.of("state", "APPROVED"),
                "pull_request", prBody("open", false, null), "repository", repository()))
                .andExpect(status().isOk());
        send("check_suite", Map.of("action", "completed", "check_suite", Map.of("status", "completed",
                "conclusion", "success", "pull_requests", List.of(Map.of("number", 38))), "repository", repository()))
                .andExpect(status().isOk());
        send("push", Map.of("ref", "refs/heads/feature/T-08-1-form",
                "commits", List.of(Map.of("message", "T-09 결제 화면도 같이 고침")), "repository", repository()))
                .andExpect(status().isOk());
        send("pull_request", pr("closed", "closed", true, "2026-11-12T05:00:00Z")).andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForMap("SELECT state, review_state, checks_state, merged_at IS NOT NULL AS merged "
                + "FROM pull_requests WHERE pull_request_id = ?", prId))
                .containsEntry("state", "MERGED").containsEntry("review_state", "APPROVED")
                .containsEntry("checks_state", "SUCCESS").containsEntry("merged", true);
        assertThat(links(prId)).containsExactlyInAnyOrder(t8 + ":AUTO", t81 + ":AUTO", t9 + ":MANUAL");
        send("ping", Map.of("zen", "hi", "repository", repository())).andExpect(status().isOk());
    }

    @Test
    void 서명이_틀리거나_연결_안_된_저장소면_막는다() throws Exception {
        byte[] body = objectMapper.writeValueAsBytes(pr("opened", "open", false, null));
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-Hub-Signature-256", sign(body, "wrong-secret"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("GITHUB_401_INVALID_SIGNATURE"));
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .header("X-GitHub-Event", "pull_request")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        byte[] other = objectMapper.writeValueAsBytes(Map.of("repository",
                Map.of("name", "other", "owner", Map.of("login", "GroceryLab"))));
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-Hub-Signature-256", sign(other, SECRET))
                        .contentType(MediaType.APPLICATION_JSON).content(other))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GITHUB_404_REPO_NOT_FOUND"));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM pull_requests WHERE github_repo_id = ?",
                Integer.class, repoId)).isZero();
    }

    private ResultActions send(String event, Object payload) throws Exception {
        byte[] body = objectMapper.writeValueAsBytes(payload);
        return mockMvc.perform(post("/api/v1/webhooks/github")
                .header("X-GitHub-Event", event)
                .header("X-GitHub-Delivery", "delivery-" + event)
                .header("X-Hub-Signature-256", sign(body, SECRET))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private Map<String, Object> pr(String action, String state, boolean merged, String mergedAt) {
        return Map.of("action", action, "number", 38, "pull_request", prBody(state, merged, mergedAt),
                "repository", repository());
    }

    private static Map<String, Object> prBody(String state, boolean merged, String mergedAt) {
        Map<String, Object> pr = new HashMap<>(Map.of("number", 38, "title", "T-08 가입 폼 레이아웃",
                "state", state, "merged", merged, "head", Map.of("ref", "feature/T-08-1-form"),
                "user", Map.of("login", "dohyun"), "html_url", "https://github.com/GroceryLab/shop/pull/38"));
        pr.put("merged_at", mergedAt);
        return pr;
    }

    // GitHub은 소유자 대소문자를 바꿔 보낼 수 있음
    private static Map<String, Object> repository() {
        return Map.of("name", "shop", "owner", Map.of("login", "grocerylab"));
    }

    private List<String> links(long prId) {
        return jdbcTemplate.queryForList("SELECT task_id || ':' || link_type FROM task_pull_requests "
                + "WHERE pull_request_id = ?", String.class, prId);
    }

    private static String sign(byte[] body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    private long task(int taskNo, Integer subNo, Long parentId) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO tasks (project_id, task_no, sub_no, parent_id, title, status, created_via, created_at,
                                   updated_at)
                VALUES (?, ?, ?, ?, '태스크', 'TODO', 'MANUAL', now(), now()) RETURNING task_id
                """, Long.class, projectId, taskNo, subNo, parentId);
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
