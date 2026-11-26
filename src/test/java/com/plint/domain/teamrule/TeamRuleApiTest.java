package com.plint.domain.teamrule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.teamrule.service.TeamRuleService;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 팀 규칙 (RULE-01 ~ 04) · 규칙 재검사 (RULE_RECHECK).
 * 팀: 대표(관리자 기획자) · 멤버. 프로젝트 반찬앱(분석 끝) · 쇼핑앱(분석 전)
 */
@SpringBootTest
@AutoConfigureMockMvc
class TeamRuleApiTest {

    private static final String DOMAIN = "@rule.test.plint";
    private static final String RULE = "마케팅 수신 동의는 필수 동의와 따로 받는다";
    private static final String R1_TEXT = "가입할 때 약관 · 개인정보 · 마케팅 동의를 한 번에 받는다.";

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
    private TeamRuleService teamRuleService;

    @MockitoBean
    private ClaudeClient claudeClient;

    // 규칙 문장과 R-01은 같은 방향(유사도 1), R-02는 직각(유사도 0)이라고 둠
    @MockitoBean
    private OpenAiEmbeddingClient embeddingClient;

    private User owner;
    private User member;
    private long teamId;
    private long projectId;
    private long otherProjectId;
    private long r1;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"), owner)).get("teamId").asLong();
        jdbcTemplate.update("""
                INSERT INTO team_member_jobs (team_member_id, job)
                SELECT team_member_id, 'PLANNER' FROM team_members WHERE team_id = ? AND user_id = ?
                ON CONFLICT DO NOTHING
                """, teamId, owner.getId());
        member = user("member", "정민호");
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, false, false, 'ACTIVE', now(), now())
                """, teamId, member.getId());
        projectId = project("반찬앱", "READY");
        otherProjectId = project("쇼핑앱", "EXTRACTED");
        long versionId = jdbcTemplate.queryForObject(
                "SELECT document_version_id FROM document_versions WHERE project_id = ?", Long.class, projectId);
        r1 = requirement(versionId, 1, R1_TEXT, 0);
        requirement(versionId, 2, "픽업 2시간 전까지 취소할 수 있다.", 1);

        when(embeddingClient.embed(anyList())).thenReturn(List.of(vector(0)));
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("""
                {"judgments": [{"requirement": 1, "violates": true, "confidence": 0.9, "severity": "HIGH",
                  "title": "가입 동의 일괄 ↔ 마케팅 동의 분리", "reason": "마케팅 동의를 필수 동의와 한 번에 받는다."}]}
                """);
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
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN "
                    + "(SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_rules WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 규칙을_추가하면_분석이_끝난_프로젝트를_재검사해_가까운_요구사항의_위반을_이슈로_만든다() throws Exception {
        JsonNode created = data(create(owner, "{\"content\": \" " + RULE + " \", \"category\": \"LEGAL\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.recheckJobs.length()").value(1))
                .andExpect(jsonPath("$.data.recheckJobs[0].projectId").value(projectId)));
        long ruleId = created.get("ruleId").asLong();
        long jobId = created.get("recheckJobs").get(0).get("jobId").asLong();
        assertThat(jdbcTemplate.queryForMap("SELECT project_id, kind, target_id FROM ai_jobs WHERE ai_job_id = ?", jobId))
                .containsEntry("project_id", projectId).containsEntry("kind", "RULE_RECHECK")
                .containsEntry("target_id", ruleId);
        assertThat(waitForJob(jobId)).isEqualTo("DONE");

        // 유사도 0.3 이상인 R-01만 AI에 보냄
        verify(claudeClient).askJson(anyString(), contains(R1_TEXT), anyMap(), anyLong());
        verify(claudeClient, never()).askJson(anyString(), contains("픽업 2시간"), anyMap(), anyLong());
        Map<String, Object> issue = jdbcTemplate.queryForMap("""
                SELECT i.issue_id, i.title, i.source, i.detect_type, i.severity, i.team_rule_id, i.assignee_id,
                       ir.requirement_id
                FROM issues i JOIN issue_requirements ir ON ir.issue_id = i.issue_id WHERE i.project_id = ?
                """, projectId);
        assertThat(issue).containsEntry("title", "가입 동의 일괄 ↔ 마케팅 동의 분리").containsEntry("source", "AI")
                .containsEntry("detect_type", "LEGAL").containsEntry("severity", "HIGH")
                .containsEntry("team_rule_id", ruleId).containsEntry("requirement_id", r1)
                .containsEntry("assignee_id", owner.getId());
        assertThat(notifications(owner, "RULE_RECHECK_DONE")).hasSize(1);

        perform(get("/api/v1/teams/" + teamId + "/rules"), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].ruleId").value(ruleId))
                .andExpect(jsonPath("$.data[0].content").value(RULE))
                .andExpect(jsonPath("$.data[0].category").value("LEGAL"))
                .andExpect(jsonPath("$.data[0].active").value(true))
                .andExpect(jsonPath("$.data[0].violationCount").value(1))
                .andExpect(jsonPath("$.data[0].violationIssueIds", org.hamcrest.Matchers.contains(((Number) issue.get("issue_id")).intValue())));

        // 재검사 상태: 이 작업이 만든 위반 1건
        perform(get("/api/v1/teams/" + teamId + "/rules/rechecks").param("jobIds", String.valueOf(jobId)), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].jobId").value(jobId))
                .andExpect(jsonPath("$.data[0].ruleId").value(ruleId))
                .andExpect(jsonPath("$.data[0].status").value("DONE"))
                .andExpect(jsonPath("$.data[0].issueCount").value(1));
        // 진행 중인 작업이 없으면 빈 목록
        perform(get("/api/v1/teams/" + teamId + "/rules/rechecks"), member)
                .andExpect(jsonPath("$.data").isEmpty());

        // 분류를 고치면 옛 위반은 닫고 고친 규칙으로 새로 찾음
        JsonNode edited = data(update(owner, ruleId, "{\"category\": \"TEAM\"}")
                .andExpect(jsonPath("$.data.closedIssues").value(1)));
        assertThat(waitForJob(edited.get("recheckJobs").get(0).get("jobId").asLong())).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForMap("SELECT status, close_reason FROM issues WHERE issue_id = ?", issue.get("issue_id")))
                .containsEntry("status", "CLOSED").containsEntry("close_reason", "RULE_CHANGED");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM issues WHERE project_id = ? AND status = 'DISCUSSION' AND detect_type = 'TEAM_RULE'
                """, Integer.class, projectId)).isEqualTo(1);
    }

    @Test
    void 끄거나_지우면_재검사하지_않고_담당자에게_알린_뒤_위반_이슈를_닫는다() throws Exception {
        long ruleId = data(create(owner, "{\"content\": \"" + RULE + "\"}")).get("ruleId").asLong();
        waitForJob(jdbcTemplate.queryForObject("SELECT MAX(ai_job_id) FROM ai_jobs WHERE target_id = ?", Long.class, ruleId));

        update(owner, ruleId, "{\"active\": false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recheckJobs").isEmpty())
                .andExpect(jsonPath("$.data.closedIssues").value(1));
        assertThat(notifications(owner, "RULE_CHANGED")).hasSize(1);
        assertThat(notifications(owner, "RULE_CHANGED").getFirst()).contains("DISABLED");
        assertThat(jdbcTemplate.queryForMap("SELECT status, close_reason FROM issues WHERE team_rule_id = ?", ruleId))
                .containsEntry("status", "CLOSED").containsEntry("close_reason", "RULE_CHANGED");

        // 다시 켜면 재검사해서 위반을 새로 만듦 (닫힌 이슈는 그대로)
        long reenabled = data(update(owner, ruleId, "{\"active\": true}")
                .andExpect(jsonPath("$.data.recheckJobs.length()").value(1))).get("recheckJobs").get(0).get("jobId").asLong();
        assertThat(waitForJob(reenabled)).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM issues WHERE team_rule_id = ? AND status = 'DISCUSSION'", Integer.class, ruleId))
                .isEqualTo(1);

        perform(delete("/api/v1/rules/" + ruleId), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recheckJobs").isEmpty())
                .andExpect(jsonPath("$.data.closedIssues").value(1));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM issues WHERE team_rule_id = ? AND status <> 'CLOSED'", Integer.class, ruleId))
                .isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT deleted_at IS NOT NULL FROM team_rules WHERE team_rule_id = ?",
                Boolean.class, ruleId)).isTrue();
        perform(get("/api/v1/teams/" + teamId + "/rules"), owner).andExpect(jsonPath("$.data").isEmpty());
        update(owner, ruleId, "{\"active\": true}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RULE_404_NOT_FOUND"));
    }

    @Test
    void 대표만_규칙을_바꾸고_입력을_검사한다() throws Exception {
        create(member, "{\"content\": \"" + RULE + "\"}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
        create(owner, "{\"content\": \"  \"}").andExpect(status().isBadRequest());
        create(owner, "{\"content\": \"" + "가".repeat(301) + "\"}").andExpect(status().isBadRequest());
        create(owner, "{\"content\": \"" + RULE + "\", \"category\": \"ETC\"}").andExpect(status().isBadRequest());
        JsonNode created = data(create(owner, "{\"content\": \"" + RULE + "\"}"));
        long ruleId = created.get("ruleId").asLong();
        waitForJob(created.get("recheckJobs").get(0).get("jobId").asLong());
        update(member, ruleId, "{\"active\": false}").andExpect(status().isForbidden());
        update(owner, ruleId, "{}").andExpect(status().isBadRequest());
        perform(delete("/api/v1/rules/" + ruleId), member).andExpect(status().isForbidden());
        perform(get("/api/v1/teams/" + teamId + "/rules"), user("outsider", "외부인")).andExpect(status().isForbidden());
    }

    @Test
    void 같은_팀에_같은_문장의_규칙은_추가하거나_고칠_수_없다() throws Exception {
        JsonNode first = data(create(owner, "{\"content\": \"" + RULE + "\"}"));
        long ruleId = first.get("ruleId").asLong();
        waitForJob(first.get("recheckJobs").get(0).get("jobId").asLong());

        // 앞뒤 · 연속 공백만 다르면 같은 규칙
        String spaced = "  " + RULE.replace(" ", "   ") + " ";
        create(owner, "{\"content\": \"" + spaced + "\", \"category\": \"LEGAL\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RULE_409_DUPLICATE"))
                .andExpect(jsonPath("$.message").value("이미 등록된 팀 규칙입니다."));

        JsonNode other = data(create(owner, "{\"content\": \"탈퇴한 회원의 개인정보는 즉시 지운다.\"}")
                .andExpect(status().isCreated()));
        long otherId = other.get("ruleId").asLong();
        waitForJob(other.get("recheckJobs").get(0).get("jobId").asLong());
        update(owner, otherId, "{\"content\": \"" + spaced + "\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RULE_409_DUPLICATE"));
        // 자기 문장의 공백만 바꾸거나 끄고 켜는 것은 됨
        update(owner, ruleId, "{\"content\": \"" + spaced + "\", \"active\": false}").andExpect(status().isOk());

        // 지운 규칙과는 겹쳐도 됨
        perform(delete("/api/v1/rules/" + ruleId), owner).andExpect(status().isOk());
        JsonNode again = data(create(owner, "{\"content\": \"" + RULE + "\"}").andExpect(status().isCreated()));
        waitForJob(again.get("recheckJobs").get(0).get("jobId").asLong());
    }

    @Test
    void 실패한_재검사는_다시_시도할_수_있다() throws Exception {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong()))
                .thenThrow(new com.plint.infra.ai.AiCallException("AI 호출 실패"));
        long ruleId = data(create(owner, "{\"content\": \"" + RULE + "\"}")).get("ruleId").asLong();
        long jobId = jdbcTemplate.queryForObject("SELECT MAX(ai_job_id) FROM ai_jobs WHERE target_id = ?", Long.class, ruleId);
        assertThat(waitForJob(jobId)).isEqualTo("FAILED");

        perform(post("/api/v1/ai-jobs/" + jobId + "/retry"), member).andExpect(status().isForbidden());
        // 꺼진 규칙: 대표가 아니면 규칙 상태를 알리지 않고 403, 대표는 404
        jdbcTemplate.update("UPDATE team_rules SET active = false WHERE team_rule_id = ?", ruleId);
        perform(post("/api/v1/ai-jobs/" + jobId + "/retry"), member).andExpect(status().isForbidden());
        perform(post("/api/v1/ai-jobs/" + jobId + "/retry"), owner).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RULE_404_NOT_FOUND"));
        jdbcTemplate.update("UPDATE team_rules SET active = true WHERE team_rule_id = ?", ruleId);
        perform(post("/api/v1/ai-jobs/" + jobId + "/retry"), owner)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.kind").value("RULE_RECHECK"));
    }

    @Test
    void AI를_기다리는_사이_규칙이_바뀌면_옛_규칙으로_이슈를_만들지_않는다() throws Exception {
        String judged = """
                {"judgments": [{"requirement": 1, "violates": true, "confidence": 0.9, "severity": "HIGH",
                  "title": "가입 동의 일괄 ↔ 마케팅 동의 분리", "reason": "마케팅 동의를 필수 동의와 한 번에 받는다."}]}
                """;
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenAnswer(invocation -> {
            jdbcTemplate.update("UPDATE team_rules SET content = '바뀐 규칙' WHERE team_id = ?", teamId);
            return judged;
        });
        long ruleId = data(create(owner, "{\"content\": \"" + RULE + "\"}")).get("ruleId").asLong();
        long jobId = jdbcTemplate.queryForObject("SELECT MAX(ai_job_id) FROM ai_jobs WHERE target_id = ?", Long.class, ruleId);

        assertThat(waitForJob(jobId)).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM issues WHERE project_id = ?", Integer.class,
                projectId)).isZero();
    }

    @Test
    void 적용_프로젝트를_고르면_그_프로젝트만_재검사하고_빠진_프로젝트의_위반은_닫는다() throws Exception {
        long thirdId = project("배달앱", "READY");
        create(owner, "{\"content\": \"" + RULE + "\", \"allProjects\": false}").andExpect(status().isBadRequest());
        create(owner, "{\"content\": \"" + RULE + "\", \"projectIds\": [999999999]}").andExpect(status().isBadRequest());

        // 배달앱 · 쇼핑앱만: 분석이 끝난 배달앱만 재검사
        JsonNode created = data(create(owner, "{\"content\": \"" + RULE + "\", \"projectIds\": [" + thirdId + ", "
                + otherProjectId + "]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.recheckJobs.length()").value(1))
                .andExpect(jsonPath("$.data.recheckJobs[0].projectId").value(thirdId)));
        long ruleId = created.get("ruleId").asLong();
        assertThat(waitForJob(created.get("recheckJobs").get(0).get("jobId").asLong())).isEqualTo("DONE");
        perform(get("/api/v1/teams/" + teamId + "/rules"), member)
                .andExpect(jsonPath("$.data[0].allProjects").value(false))
                .andExpect(jsonPath("$.data[0].projects.length()").value(2))
                .andExpect(jsonPath("$.data[0].projects[0].projectId").value(thirdId))
                .andExpect(jsonPath("$.data[0].projects[0].name").value("배달앱"))
                .andExpect(jsonPath("$.data[0].projects[1].name").value("쇼핑앱"));
        // 새 버전 뒤 재검사도 적용 프로젝트만
        assertThat(teamRuleService.recheckProject(projectId, teamId)).isZero();

        // 반찬앱으로 바꾸면 새로 들어온 반찬앱만 재검사
        JsonNode moved = data(update(owner, ruleId, "{\"projectIds\": [" + projectId + "]}")
                .andExpect(jsonPath("$.data.recheckJobs.length()").value(1))
                .andExpect(jsonPath("$.data.recheckJobs[0].projectId").value(projectId))
                .andExpect(jsonPath("$.data.closedIssues").value(0)));
        assertThat(waitForJob(moved.get("recheckJobs").get(0).get("jobId").asLong())).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM issues WHERE team_rule_id = ? AND project_id = ? AND status = 'DISCUSSION'",
                Integer.class, ruleId, projectId)).isEqualTo(1);

        // 반찬앱을 빼면 그 위반을 닫고 담당자에게 알림
        JsonNode back = data(update(owner, ruleId, "{\"projectIds\": [" + thirdId + "]}")
                .andExpect(jsonPath("$.data.closedIssues").value(1))
                .andExpect(jsonPath("$.data.recheckJobs.length()").value(1))
                .andExpect(jsonPath("$.data.recheckJobs[0].projectId").value(thirdId)));
        assertThat(waitForJob(back.get("recheckJobs").get(0).get("jobId").asLong())).isEqualTo("DONE");
        assertThat(notifications(owner, "RULE_CHANGED")).hasSize(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM issues WHERE team_rule_id = ? AND status <> 'CLOSED'", Integer.class, ruleId))
                .isZero();

        // 전체로 바꾸면 새로 들어온 반찬앱만 재검사
        JsonNode all = data(update(owner, ruleId, "{\"allProjects\": true}")
                .andExpect(jsonPath("$.data.closedIssues").value(0))
                .andExpect(jsonPath("$.data.recheckJobs.length()").value(1))
                .andExpect(jsonPath("$.data.recheckJobs[0].projectId").value(projectId)));
        assertThat(waitForJob(all.get("recheckJobs").get(0).get("jobId").asLong())).isEqualTo("DONE");
        perform(get("/api/v1/teams/" + teamId + "/rules"), member)
                .andExpect(jsonPath("$.data[0].allProjects").value(true))
                .andExpect(jsonPath("$.data[0].projects").isEmpty());
    }

    @Test
    void AI를_기다리는_사이_적용_프로젝트에서_빠지면_이슈를_만들지_않는다() throws Exception {
        String judged = """
                {"judgments": [{"requirement": 1, "violates": true, "confidence": 0.9, "severity": "HIGH",
                  "title": "가입 동의 일괄 ↔ 마케팅 동의 분리", "reason": "마케팅 동의를 필수 동의와 한 번에 받는다."}]}
                """;
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenAnswer(invocation -> {
            jdbcTemplate.update("UPDATE team_rules SET all_projects = false WHERE team_id = ?", teamId);
            return judged;
        });
        long ruleId = data(create(owner, "{\"content\": \"" + RULE + "\"}")).get("ruleId").asLong();
        long jobId = jdbcTemplate.queryForObject("SELECT MAX(ai_job_id) FROM ai_jobs WHERE target_id = ?", Long.class, ruleId);

        assertThat(waitForJob(jobId)).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM issues WHERE project_id = ?", Integer.class,
                projectId)).isZero();
    }

    private ResultActions create(User user, String body) throws Exception {
        return perform(post("/api/v1/teams/" + teamId + "/rules").contentType(MediaType.APPLICATION_JSON).content(body), user);
    }

    private ResultActions update(User user, long ruleId, String body) throws Exception {
        return perform(patch("/api/v1/rules/" + ruleId).contentType(MediaType.APPLICATION_JSON).content(body), user);
    }

    private long project(String name, String versionStatus) {
        long id = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, ?, now()) RETURNING project_id",
                Long.class, teamId, name);
        jdbcTemplate.update("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, 1, 0, 'PASTE', '{"type": "doc", "content": []}', ?, ?, now())
                """, id, versionStatus, owner.getId());
        return id;
    }

    // axis 방향 단위 벡터를 임베딩으로
    private long requirement(long versionId, int reqNo, String text, int axis) {
        long id = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority_confirmed, created_via, created_at)
                VALUES (?, ?, '{POLICY}', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId, reqNo);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, embedding, created_at)
                VALUES (?, ?, '1. 회원', ?, CAST(? AS vector), now())
                """, id, versionId, text, literal(vector(axis)));
        return id;
    }

    private static float[] vector(int axis) {
        float[] vector = new float[OpenAiEmbeddingClient.DIMENSIONS];
        vector[axis] = 1f;
        return vector;
    }

    private static String literal(float[] vector) {
        StringBuilder literal = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            literal.append(i == 0 ? "" : ",").append(vector[i]);
        }
        return literal.append(']').toString();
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

    private List<String> notifications(User user, String type) {
        return jdbcTemplate.queryForList("SELECT payload::text FROM notifications WHERE user_id = ? AND type = ?",
                String.class, user.getId(), type);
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
