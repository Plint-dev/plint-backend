package com.plint.domain.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.github.GithubRepoClient;
import com.plint.infra.github.GithubRepoClient.Repo;
import com.plint.infra.github.TokenCipher;

/**
 * GitHub 저장소 연결 상태 · 연결 · 해제 (TSK-12 ~ 14). GitHub API는 목, 암호화 키는 테스트용
 */
@SpringBootTest(properties = {
        "github.repo.token-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "github.repo.webhook-url=https://plint.test/api/v1/webhooks/github"})
@AutoConfigureMockMvc
class GithubRepoApiTest {

    private static final String DOMAIN = "@githubrepo.test.plint";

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

    @MockitoBean
    private GithubRepoClient githubRepoClient;

    private User owner;
    private User developer;
    private long teamId;
    private long projectId;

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
                .param("text", "1. 주문")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)))).get("projectId").asLong();
        developer = member("dev", "박도현", "BACKEND");

        when(githubRepoClient.verify(eq("grocerylab"), eq("shop"), anyString())).thenReturn(new Repo("GroceryLab", "shop"));
        when(githubRepoClient.verify(eq("grocerylab"), eq("admin"), anyString())).thenReturn(new Repo("GroceryLab", "admin"));
        when(githubRepoClient.verify(eq("grocerylab"), eq("secret"), anyString()))
                .thenThrow(new BusinessException(ErrorCode.GITHUB_404_REPO_NOT_FOUND));
        when(githubRepoClient.verify(eq("grocerylab"), eq("shop"), eq("bad-token")))
                .thenThrow(new BusinessException(ErrorCode.GITHUB_400_AUTH_FAILED));
        when(githubRepoClient.createHook(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(77L);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM github_repos WHERE project_id IN (" + projects + ")");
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
    void 저장소를_연결하면_토큰을_암호화해_저장하고_웹훅을_등록한다() throws Exception {
        getStatus(developer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.connected").value(false))
                .andExpect(jsonPath("$.data.owner").doesNotExist());

        connect("grocerylab", "shop", "ghp_first", developer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.connected").value(true))
                .andExpect(jsonPath("$.data.owner").value("GroceryLab"))
                .andExpect(jsonPath("$.data.name").value("shop"))
                .andExpect(jsonPath("$.data.webhookStatus").value("OK"))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT access_token_enc, webhook_secret_enc, webhook_id FROM github_repos WHERE project_id = ?", projectId);
        assertThat((String) row.get("access_token_enc")).isNotEqualTo("ghp_first");
        assertThat(tokenCipher.decrypt((String) row.get("access_token_enc"))).isEqualTo("ghp_first");
        String secret = tokenCipher.decrypt((String) row.get("webhook_secret_enc"));
        assertThat(secret).hasSize(64);
        verify(githubRepoClient).createHook("GroceryLab", "shop", "ghp_first",
                "https://plint.test/api/v1/webhooks/github", secret);
        getStatus(developer).andExpect(jsonPath("$.data.connectedAt").exists());

        // 다른 저장소로 바꾸면 앞 저장소 웹훅을 지우고 행은 끊은 채로 남김
        connect("grocerylab", "admin", "ghp_second", developer).andExpect(jsonPath("$.data.name").value("admin"));
        verify(githubRepoClient).deleteHook("GroceryLab", "shop", "ghp_first", 77L);
        assertThat(jdbcTemplate.queryForList("SELECT name || ':' || (disconnected_at IS NULL) FROM github_repos "
                + "WHERE project_id = ? ORDER BY github_repo_id", String.class, projectId))
                .containsExactly("shop:false", "admin:true");

        // 끊었던 저장소를 다시 연결하면 그 행을 다시 씀
        connect("grocerylab", "shop", "ghp_third", developer).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForList("SELECT name || ':' || (disconnected_at IS NULL) FROM github_repos "
                + "WHERE project_id = ? ORDER BY github_repo_id", String.class, projectId))
                .containsExactly("shop:true", "admin:false");

        mockMvc.perform(delete(url()).header(HttpHeaders.AUTHORIZATION, bearer(developer))).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM github_repos WHERE project_id = ? "
                + "AND access_token_enc IS NOT NULL", Integer.class, projectId)).isZero();
        getStatus(developer).andExpect(jsonPath("$.data.connected").value(false));
        mockMvc.perform(delete(url()).header(HttpHeaders.AUTHORIZATION, bearer(developer)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GITHUB_404_NOT_CONNECTED"));
    }

    @Test
    void 토큰_오류_없는_저장소_권한을_막는다() throws Exception {
        connect("grocerylab", "shop", "bad-token", developer).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GITHUB_400_AUTH_FAILED"));
        connect("grocerylab", "secret", "ghp", developer).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GITHUB_404_REPO_NOT_FOUND"));
        connect("grocery lab", "shop", "ghp", developer).andExpect(status().isBadRequest());
        connect("grocerylab", "shop", "", developer).andExpect(status().isBadRequest());
        connect("grocerylab", "shop", "ghp", owner).andExpect(status().isForbidden());
        getStatus(owner).andExpect(status().isForbidden());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM github_repos WHERE project_id = ?",
                Integer.class, projectId)).isZero();
    }

    private ResultActions getStatus(User user) throws Exception {
        return mockMvc.perform(get(url()).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions connect(String repoOwner, String name, String token, User user) throws Exception {
        return mockMvc.perform(put(url())
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("owner", repoOwner, "name", name,
                        "accessToken", token))));
    }

    private String url() {
        return "/api/v1/projects/" + projectId + "/github";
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
