package com.plint.domain.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.feedback.repository.FeedbackRepository;
import com.plint.domain.feedback.service.AppStoreCollectJob;
import com.plint.domain.feedback.service.FeedbackClassifyWorker;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.util.KstTime;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.appstore.AppStoreClient;
import com.plint.infra.appstore.AppStoreClient.App;
import com.plint.infra.appstore.AppStoreClient.Review;

/**
 * 사용자 피드백 (FDB-01 ~ 05) · 앱스토어 리뷰 수집 · AI 분류. 팀: 대표 · 멤버, 프로젝트 반찬앱
 */
@SpringBootTest
@AutoConfigureMockMvc
class FeedbackApiTest {

    private static final String DOMAIN = "@feedback.test.plint";
    // 분류는 오래된 피드백부터 번호를 매김 (r3 → r2 → r1)
    private static final String CLASSIFIED = """
            {"results": [
              {"feedback": 1, "spam": false, "category": "SUGGESTION", "topic": "알림 설정"},
              {"feedback": 2, "spam": true, "category": "NONE", "topic": ""},
              {"feedback": 3, "spam": false, "category": "BUG", "topic": "결제 오류"}]}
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
    private FeedbackClassifyWorker feedbackClassifyWorker;

    @Autowired
    private AppStoreCollectJob appStoreCollectJob;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @MockitoBean
    private ClaudeClient claudeClient;

    @MockitoBean
    private AppStoreClient appStoreClient;

    private User owner;
    private User member;
    private long projectId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        long teamId = data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"), owner)).get("teamId").asLong();
        member = user("member", "정민호");
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, true, false, 'ACTIVE', now(), now())
                """, teamId, member.getId());
        projectId = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, '반찬앱', now()) RETURNING project_id",
                Long.class, teamId);
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn(CLASSIFIED);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id IN (" + users + ")");
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM feedbacks WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM feedback_topics WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    // ---- FDB-03 · 04 · 05

    @Test
    void 대표가_설정을_열면_폼_링크가_생기고_공개_폼으로_피드백을_받는다() throws Exception {
        perform(get(settingsUrl()), member).andExpect(status().isForbidden());
        String formUrl = data(perform(get(settingsUrl()), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.formReceiving").value(true))
                .andExpect(jsonPath("$.data.autoCollect").value(false))
                .andExpect(jsonPath("$.data.lastCollectedAt").doesNotExist())).get("formUrl").asString();
        String slug = formUrl.substring(formUrl.lastIndexOf('/') + 1);
        assertThat(formUrl).contains("/f/");

        String ip = "10.0.%d.%d".formatted((int) (Math.random() * 250), (int) (Math.random() * 250));
        submit(slug, "간편결제하다가 오류가 났는데 돈은 빠져나갔어요.", ip).andExpect(status().isCreated());
        submit(slug, "짧음", ip).andExpect(status().isBadRequest());
        submit("no-such-form", "피드백 내용입니다.", ip).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FEEDBACK_404_FORM_NOT_FOUND"));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM feedbacks WHERE project_id = ? AND source = 'FORM'",
                Integer.class, projectId)).isEqualTo(1);

        // 같은 IP는 분당 5번까지
        submit(slug, "피드백 내용입니다.", ip).andExpect(status().isCreated());
        submit(slug, "피드백 내용입니다.", ip).andExpect(status().isCreated());
        submit(slug, "피드백 내용입니다.", ip).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("FEEDBACK_429_TOO_MANY_REQUESTS"));

        // 폼 받기를 끄면 거절
        perform(patch(settingsUrl()).contentType(MediaType.APPLICATION_JSON).content("{\"formReceiving\": false}"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.formReceiving").value(false));
        submit(slug, "피드백 내용입니다.", "10.9.9." + (int) (Math.random() * 250)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEEDBACK_403_FORM_CLOSED"));
    }

    @Test
    void 자동_수집을_켜려면_앱스토어_앱이_필요하고_플레이스토어_ID는_저장만_한다() throws Exception {
        patchSettings("{\"autoCollect\": true}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FEEDBACK_400_STORE_ID_REQUIRED"));
        patchSettings("{\"appStoreId\": \"abc\"}").andExpect(status().isBadRequest());
        patchSettings("{\"playStoreId\": \"not a package\"}").andExpect(status().isBadRequest());
        patchSettings("{\"autoCollect\": true, \"appStoreId\": \"1234567\", \"playStoreId\": \"com.grosery.shop\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.autoCollect").value(true));
        perform(get(settingsUrl()), owner)
                .andExpect(jsonPath("$.data.appStoreId").value("1234567"))
                .andExpect(jsonPath("$.data.playStoreId").value("com.grosery.shop"));
        // 앱을 지우면 자동 수집도 꺼야 함
        patchSettings("{\"appStoreId\": \"\"}").andExpect(status().isBadRequest());
    }

    // ---- 앱스토어 수집 · AI 분류 · FDB-01 · 02

    @Test
    void 앱스토어_리뷰를_모아_분류하면_주제와_목록에_보인다() throws Exception {
        patchSettings("{\"autoCollect\": true, \"appStoreId\": \"1234567\"}").andExpect(status().isOk());
        OffsetDateTime now = OffsetDateTime.now();
        when(appStoreClient.reviewsAfter(eq("1234567"), any())).thenReturn(List.of(
                new Review("r1", "결제 오류\n돈만 빠져나가요", now.minusHours(1)),
                new Review("r2", "광고 클릭하세요 www.spam", now.minusHours(2)),
                new Review("r3", "알림을 끌 수 있으면 좋겠어요", now.minusHours(3))));

        assertThat(appStoreCollectJob.collect(feedbackRepository.find(projectId).orElseThrow())).isEqualTo(3);
        // 같은 리뷰는 두 번 저장하지 않음
        assertThat(appStoreCollectJob.collect(feedbackRepository.find(projectId).orElseThrow())).isZero();
        waitUntilClassified();

        perform(get("/api/v1/projects/" + projectId + "/feedback/topics"), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.topics.length()").value(2))
                .andExpect(jsonPath("$.data.topics[0].count").value(1))
                .andExpect(jsonPath("$.data.topics[0].surge").value(false))
                .andExpect(jsonPath("$.data.spamExcluded").value(1))
                .andExpect(jsonPath("$.data.classifying").value(false));
        perform(get("/api/v1/projects/" + projectId + "/feedbacks"), member)
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.items[0].content").value("결제 오류\n돈만 빠져나가요"))
                .andExpect(jsonPath("$.data.items[0].category").value("BUG"))
                .andExpect(jsonPath("$.data.items[0].source").value("APP_STORE"))
                .andExpect(jsonPath("$.data.items[0].topic").value("결제 오류"))
                .andExpect(jsonPath("$.data.items[0].issueLabel").doesNotExist());
        perform(get("/api/v1/projects/" + projectId + "/feedbacks").param("categories", "SUGGESTION"), member)
                .andExpect(jsonPath("$.data.items[0].topic").value("알림 설정"))
                .andExpect(jsonPath("$.data.totalElements").value(1));
        perform(get("/api/v1/projects/" + projectId + "/feedbacks").param("topicId", "-1"), member)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FEEDBACK_404_TOPIC_NOT_FOUND"));
        perform(get("/api/v1/projects/" + projectId + "/feedbacks").param("sources", "EMAIL"), member)
                .andExpect(status().isBadRequest());
        perform(get(settingsUrl()), owner).andExpect(jsonPath("$.data.lastCollectedAt").isString());
    }

    @Test
    void 늦게_올라온_리뷰를_위해_조금_앞부터_읽고_앱을_바꾸면_처음부터_모은다() throws Exception {
        patchSettings("{\"autoCollect\": true, \"appStoreId\": \"1234567\"}").andExpect(status().isOk());
        when(appStoreClient.reviewsAfter(anyString(), any())).thenReturn(List.of());
        jdbcTemplate.update("UPDATE feedback_settings SET last_collected_at = '2026-11-10 03:00' WHERE project_id = ?",
                projectId);

        appStoreCollectJob.collect(feedbackRepository.find(projectId).orElseThrow());
        verify(appStoreClient).reviewsAfter(eq("1234567"),
                eq(LocalDateTime.of(2026, 11, 8, 3, 0).atZone(KstTime.ZONE).toOffsetDateTime()));

        patchSettings("{\"appStoreId\": \"7654321\"}").andExpect(status().isOk());
        assertThat(feedbackRepository.find(projectId).orElseThrow().lastCollectedAt()).isNull();
    }

    @Test
    void AI가_계속_틀리게_답한_피드백은_세_번까지만_묻는다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("{\"results\": []}");
        jdbcTemplate.update("""
                INSERT INTO feedbacks (project_id, source, content, written_at) VALUES (?, 'FORM', '알 수 없는 내용', now())
                """, projectId);

        for (int i = 0; i < FeedbackRepository.MAX_CLASSIFY_ATTEMPTS; i++) {
            assertThat(feedbackRepository.projectsWithUnclassified()).contains(projectId);
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id = ?", projectId);
            feedbackClassifyWorker.start(projectId);
            waitUntilClassified();
        }
        assertThat(feedbackRepository.projectsWithUnclassified()).doesNotContain(projectId);
    }

    @Test
    void 최근_24시간에_몰린_주제는_급증으로_표시한다() throws Exception {
        long topicId = jdbcTemplate.queryForObject(
                "INSERT INTO feedback_topics (project_id, name) VALUES (?, '결제 오류') RETURNING feedback_topic_id",
                Long.class, projectId);
        for (int i = 0; i < 10; i++) {
            jdbcTemplate.update("""
                    INSERT INTO feedbacks (project_id, feedback_topic_id, source, content, category, written_at)
                    VALUES (?, ?, 'FORM', '결제가 안 돼요', 'BUG', now() - interval '1 hour')
                    """, projectId, topicId);
        }
        perform(get("/api/v1/projects/" + projectId + "/feedback/topics"), member)
                .andExpect(jsonPath("$.data.topics[0].count").value(10))
                .andExpect(jsonPath("$.data.topics[0].surge").value(true));
    }

    @Test
    void 앱_이름으로_앱스토어_앱을_찾는다() throws Exception {
        when(appStoreClient.search("반찬앱")).thenReturn(List.of(new App("1234567", "반찬앱", "그로서리랩", "https://icon")));
        perform(get("/api/v1/feedback/app-store/search").param("q", "반찬앱"), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].appStoreId").value("1234567"))
                .andExpect(jsonPath("$.data[0].developer").value("그로서리랩"));
        when(appStoreClient.search("장애")).thenThrow(new AppStoreClient.AppStoreException("down", null));
        perform(get("/api/v1/feedback/app-store/search").param("q", "장애"), member)
                .andExpect(status().isServiceUnavailable());
    }

    private void waitUntilClassified() throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            Integer left = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM ai_jobs WHERE project_id = ? AND kind = 'FEEDBACK_CLASSIFY' AND status IN ('QUEUED', 'RUNNING')
                    """, Integer.class, projectId);
            Integer jobs = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ai_jobs WHERE project_id = ? AND kind = 'FEEDBACK_CLASSIFY'", Integer.class, projectId);
            if (jobs != null && jobs > 0 && left != null && left == 0) {
                return;
            }
            Thread.sleep(100);
        }
    }

    private String settingsUrl() {
        return "/api/v1/projects/" + projectId + "/feedback/settings";
    }

    private ResultActions patchSettings(String body) throws Exception {
        return perform(patch(settingsUrl()).contentType(MediaType.APPLICATION_JSON).content(body), owner);
    }

    private ResultActions submit(String slug, String content, String ip) throws Exception {
        return mockMvc.perform(post("/api/v1/public/forms/" + slug + "/feedbacks")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\": \"" + content + "\"}"));
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, User user) throws Exception {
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
}
