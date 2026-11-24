package com.plint.domain.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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

import com.plint.domain.document.service.DocumentSegmenter;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.util.KstTime;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 이슈 결정 (ISS-10) · 승인된 수정안 원문 반영 · 홈의 결정할 이슈 · 나에게 온 의견 요청 (TEAM-20).
 * 팀: 대표(관리자 기획자) · 관리자 개발자 · QA 멤버 · 디자인 멤버
 */
@SpringBootTest
@AutoConfigureMockMvc
class DecisionApiTest {

    private static final String DOMAIN = "@decision.test.plint";
    private static final String R1_TEXT = "가입 시 SMS 2단계 인증을 필수로 한다.";
    private static final String R2_TEXT = "가입은 30초 안에 끝나야 한다.";
    private static final String SOURCE = "1. 회원\n" + R1_TEXT + " " + R2_TEXT + "\n2. 결제\n카드로만 결제한다.";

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

    // 결정 반영 뒤 재검사(REVERIFY)가 실제 AI를 부르지 않게
    @MockitoBean
    private ClaudeClient claudeClient;

    private User owner;
    private User developer;
    private User qa;
    private User designer;
    private long teamId;
    private long projectId;
    private long versionId;
    private long r1;
    private long issueId;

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
                .param("text", SOURCE)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))));
        projectId = created.get("projectId").asLong();
        versionId = created.get("versionId").asLong();
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY' WHERE document_version_id = ?", versionId);
        developer = member("dev", "정개발", "BACKEND", true);
        qa = member("qa", "오큐에이", "QA", false);
        designer = member("design", "오지수", "DESIGN", false);

        when(embeddingClient.embed(anyList())).thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).stream()
                .map(text -> vector(0.5f)).toList());

        r1 = requirement(1, R1_TEXT);
        issueId = issue(1, "가입 30초 ↔ 2단계 인증", qa, today().plusDays(5));
        link(issueId, r1);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String issues = "SELECT issue_id FROM issues WHERE project_id IN (" + projects + ")";
            waitForJobs(projects);
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM conflict_candidates WHERE document_version_id IN "
                    + "(SELECT document_version_id FROM document_versions WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM task_update_batches WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM notifications WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM decisions WHERE issue_id IN (" + issues + ")");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN "
                    + "(SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM document_sentences WHERE document_version_id IN "
                    + "(SELECT document_version_id FROM document_versions WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM document_chunks WHERE document_version_id IN "
                    + "(SELECT document_version_id FROM document_versions WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    // ---- ISS-10 이슈 결정

    @Test
    void 기획자가_수정안과_함께_승인하면_결정과_수정안을_저장하고_의견_낸_사람과_올린_사람에게_알린다() throws Exception {
        long requestId = opinionRequest(issueId);
        opinion(requestId, designer, "결제 때만 인증해도 될 것 같아요");
        opinion(requestId, developer, null);   // 요청만 받고 안 씀
        long optionId = option(issueId);

        decide(owner, """
                {"result": "APPROVED", "reason": "가입 이탈을 줄이는 것이 1차 목표라서", "optionId": %d,
                 "changes": [{"requirementId": %d, "afterText": " 2단계 인증은 결제할 때만 요구한다. "}]}
                """.formatted(optionId, r1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisionId").isNumber())
                .andExpect(jsonPath("$.data.issueStatus").value("APPLIED"))
                .andExpect(jsonPath("$.data.appliedVersion").value("v1.1"))
                .andExpect(jsonPath("$.data.reverifyJobId").isNumber())
                .andExpect(jsonPath("$.data.taskUpdateBatchId").doesNotExist());

        assertThat(issueStatus(issueId)).isEqualTo("APPLIED");
        Map<String, Object> decision = jdbcTemplate.queryForMap(
                "SELECT decision_id, result, reason, issue_option_id, decided_by FROM decisions WHERE issue_id = ?", issueId);
        assertThat(decision).containsEntry("result", "APPROVED")
                .containsEntry("reason", "가입 이탈을 줄이는 것이 1차 목표라서")
                .containsEntry("issue_option_id", optionId)
                .containsEntry("decided_by", owner.getId());
        assertThat(jdbcTemplate.queryForMap("SELECT requirement_id, before_text, after_text FROM decision_changes WHERE decision_id = ?",
                decision.get("decision_id")))
                .containsEntry("requirement_id", r1)
                .containsEntry("before_text", R1_TEXT)
                .containsEntry("after_text", "2단계 인증은 결제할 때만 요구한다.");

        // 의견을 낸 디자이너 · 올린 QA에게만 (안 쓴 개발자 · 결정한 본인은 빼고)
        assertThat(notified(qa)).containsExactly("2단계 인증은 결제할 때만 요구한다.");
        assertThat(notified(designer)).containsExactly("2단계 인증은 결제할 때만 요구한다.");
        assertThat(notified(developer)).isEmpty();
        assertThat(notified(owner)).isEmpty();

        // 상세에 결정이 보이고, 결정 뒤에는 다시 결정 · 의견 쓰기 못 함
        mockMvc.perform(get("/api/v1/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, bearer(qa)))
                .andExpect(jsonPath("$.data.decision.result").value("APPROVED"))
                .andExpect(jsonPath("$.data.decision.decidedBy").value("한서윤"))
                .andExpect(jsonPath("$.data.decision.appliedVersion").value("v1.1"))
                .andExpect(jsonPath("$.data.decision.option.label").value("A"))
                .andExpect(jsonPath("$.data.decision.changes[0].label").value("R-01"))
                .andExpect(jsonPath("$.data.decision.changes[0].beforeText").value(R1_TEXT))
                .andExpect(jsonPath("$.data.decision.changes[0].afterText").value("2단계 인증은 결제할 때만 요구한다."))
                .andExpect(jsonPath("$.data.permissions.canDecide").value(false));
        decide(owner, "{\"result\": \"REJECTED\", \"reason\": \"다시\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_ALREADY_DECIDED"));
    }

    @Test
    void 요구사항이_걸린_이슈는_관리자_기획자만_안_걸린_이슈는_관리자_누구나_결정한다() throws Exception {
        decide(developer, "{\"result\": \"REJECTED\", \"reason\": \"이유\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ISSUE_403_CANNOT_DECIDE"))
                .andExpect(jsonPath("$.message").value("요구사항이 걸린 이슈는 관리자 기획자만 결정할 수 있습니다."));
        decide(qa, "{\"result\": \"REJECTED\", \"reason\": \"이유\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ISSUE_403_CANNOT_DECIDE"));
        decide(user("outsider", "외부인"), "{\"result\": \"REJECTED\", \"reason\": \"이유\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_403_NOT_MEMBER"));
        assertThat(issueStatus(issueId)).isEqualTo("DISCUSSION");

        long plain = issue(2, "알림 문구 정하기", owner, null);
        decide(plain, developer, "{\"result\": \"REJECTED\", \"reason\": \"지금 문구로 충분해서\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueStatus").value("REJECTED"));
        // 요구사항이 없는 이슈는 수정안 없이 승인
        long plain2 = issue(3, "온보딩 문구", owner, null);
        decide(plain2, developer, "{\"result\": \"APPROVED\", \"reason\": \"좋아요\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueStatus").value("APPROVED"));
        // 결정한 사람이 올린 사람이면 알리지 않음, 올린 사람이 다르면 알림
        assertThat(notified(developer)).isEmpty();
        assertThat(notified(owner)).containsExactly("알림 문구 정하기 이슈를 반려했어요", "온보딩 문구 이슈를 승인했어요");
    }

    @Test
    void 보류한_이슈는_다시_결정할_수_있고_결정을_덮어쓴다() throws Exception {
        decide(owner, "{\"result\": \"HELD\", \"reason\": \"개발 일정 확인 후\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueStatus").value("HELD"));
        assertThat(issueStatus(issueId)).isEqualTo("HELD");
        long decisionId = jdbcTemplate.queryForObject("SELECT decision_id FROM decisions WHERE issue_id = ?", Long.class, issueId);

        decide(owner, """
                {"result": "APPROVED", "reason": "일정 확인함",
                 "changes": [{"requirementId": %d, "afterText": "2단계 인증은 결제할 때만 요구한다."}]}
                """.formatted(r1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisionId").value(decisionId))
                .andExpect(jsonPath("$.data.issueStatus").value("APPLIED"));
        assertThat(jdbcTemplate.queryForMap("SELECT result, reason FROM decisions WHERE issue_id = ?", issueId))
                .containsEntry("result", "APPROVED").containsEntry("reason", "일정 확인함");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM decision_changes WHERE decision_id = ?",
                Integer.class, decisionId)).isEqualTo(1);
    }

    @Test
    void 문장을_그대로_두고_승인하면_버전_없이_결정만_저장하고_반영으로_끝낸다() throws Exception {
        long requestId = opinionRequest(issueId);
        opinion(requestId, designer, "지금 문장이 맞아요");

        decide(owner, change("APPROVED", r1, " " + R1_TEXT + " "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueStatus").value("APPLIED"))
                .andExpect(jsonPath("$.data.appliedVersion").doesNotExist())
                .andExpect(jsonPath("$.data.reverifyJobId").doesNotExist())
                .andExpect(jsonPath("$.data.taskUpdateBatchId").doesNotExist());

        assertThat(issueStatus(issueId)).isEqualTo("APPLIED");
        Map<String, Object> decision = jdbcTemplate.queryForMap(
                "SELECT decision_id, result, applied_version_id FROM decisions WHERE issue_id = ?", issueId);
        assertThat(decision).containsEntry("result", "APPROVED");
        assertThat(decision.get("applied_version_id")).isNull();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM decision_changes WHERE decision_id = ?",
                Integer.class, decision.get("decision_id"))).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM document_versions WHERE project_id = ?",
                Integer.class, projectId)).isEqualTo(1);
        mockMvc.perform(get("/api/v1/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.decision.appliedVersion").doesNotExist())
                .andExpect(jsonPath("$.data.decision.changes").isEmpty());
        assertThat(notified(designer)).singleElement().satisfies(text -> assertThat(text).endsWith("승인했어요"));
    }

    @Test
    void 결정_입력_검사() throws Exception {
        decide(owner, "{\"result\": \"APPROVED\", \"reason\": \"  \"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("결정 사유를 입력해 주세요."));
        decide(owner, "{\"result\": \"DONE\", \"reason\": \"이유\"}").andExpect(status().isBadRequest());
        decide(owner, "{\"reason\": \"이유\"}").andExpect(status().isBadRequest());
        decide(owner, "{\"result\": \"APPROVED\", \"reason\": \"이유\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("수정안")));
        decide(owner, change("APPROVED", r1, "   ")).andExpect(status().isBadRequest());
        decide(owner, change("REJECTED", r1, "바꾼 문장")).andExpect(status().isBadRequest());
        long other = requirement(2, "다른 문장");
        decide(owner, change("APPROVED", other, "바꾼 문장")).andExpect(status().isBadRequest());
        decide(owner, """
                {"result": "APPROVED", "reason": "이유", "changes": [
                  {"requirementId": %d, "afterText": "하나"}, {"requirementId": %d, "afterText": "둘"}]}
                """.formatted(r1, r1)).andExpect(status().isBadRequest());
        long otherOption = option(issue(2, "다른 이슈", owner, null));
        decide(owner, "{\"result\": \"REJECTED\", \"reason\": \"이유\", \"optionId\": " + otherOption + "}")
                .andExpect(status().isBadRequest());

        // 걸린 요구사항이 기획서에서 지워졌으면 승인 못 함 (반려 · 보류는 됨)
        jdbcTemplate.update("UPDATE requirements SET deleted_in_version_id = ? WHERE requirement_id = ?", versionId, r1);
        decide(owner, change("APPROVED", r1, "바꾼 문장")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("R-01 요구사항이 삭제")));
        assertThat(issueStatus(issueId)).isEqualTo("DISCUSSION");
        decide(owner, "{\"result\": \"HELD\", \"reason\": \"요구사항 검토 먼저\"}").andExpect(status().isOk());

        decide(-1L, owner, "{\"result\": \"HELD\", \"reason\": \"이유\"}").andExpect(status().isNotFound());
    }

    // ---- 승인된 수정안 원문 반영 · 작은 버전

    @Test
    void 수정안과_함께_승인하면_원문을_바꾼_작은_버전을_만들고_모든_요구사항을_옮긴다() throws Exception {
        long r2 = requirement(2, R2_TEXT);
        long manual = requirement(3, "원문에 없는 문장");
        String after = "2단계 인증은 결제할 때만 요구한다.";

        decide(owner, change("APPROVED", r1, after))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueStatus").value("APPLIED"))
                .andExpect(jsonPath("$.data.appliedVersion").value("v1.1"));

        Map<String, Object> applied = jdbcTemplate.queryForMap("""
                SELECT v.document_version_id, v.major, v.minor, v.source, v.status, v.file_key, v.created_by
                FROM decisions d JOIN document_versions v ON v.document_version_id = d.applied_version_id
                WHERE d.issue_id = ?
                """, issueId);
        assertThat(applied).containsEntry("major", 1).containsEntry("minor", 1).containsEntry("source", "DECISION")
                .containsEntry("status", "READY").containsEntry("file_key", null)
                .containsEntry("created_by", owner.getId());
        long newVersion = (Long) applied.get("document_version_id");

        // 원문은 R-01 자리만 바뀌고, 이전 버전 원문은 그대로
        String newPlain = plain(newVersion);
        assertThat(newPlain).isEqualTo("1. 회원\n" + after + " " + R2_TEXT + "\n2. 결제\n카드로만 결제한다.");
        assertThat(plain(versionId)).isEqualTo(SOURCE);

        // R-01은 바꾼 문장 · 새 위치 · 새 임베딩, R-02는 위치만 밀림, 위치 없던 문장은 그대로 옮김
        Map<String, Object> rev1 = revision(r1, newVersion);
        assertThat(rev1).containsEntry("text", after).containsEntry("section_title", "1. 회원");
        assertThat(newPlain.substring((Integer) rev1.get("start_offset"), (Integer) rev1.get("end_offset"))).isEqualTo(after);
        assertThat(rev1.get("first_dim")).isEqualTo(0.5f);
        Map<String, Object> rev2 = revision(r2, newVersion);
        assertThat(rev2).containsEntry("text", R2_TEXT);
        assertThat(newPlain.substring((Integer) rev2.get("start_offset"), (Integer) rev2.get("end_offset"))).isEqualTo(R2_TEXT);
        assertThat(rev2.get("first_dim")).isEqualTo(0.1f);
        assertThat(revision(manual, newVersion)).containsEntry("start_offset", null).containsEntry("text", "원문에 없는 문장");

        // 새 버전도 조각 · 문장으로 나뉘어 있음
        assertThat(jdbcTemplate.queryForList("SELECT text FROM document_sentences WHERE document_version_id = ? ORDER BY seq",
                String.class, newVersion)).contains(after);

        // 요구사항 목록 · 상세는 새 버전 문장
        mockMvc.perform(get("/api/v1/requirements/" + r1).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.text").value(after))
                .andExpect(jsonPath("$.data.previous.version").value("v1"))
                .andExpect(jsonPath("$.data.previous.text").value(R1_TEXT))
                .andExpect(jsonPath("$.data.decision.label").value("I-01"));
    }

    // ---- 작은 버전 하루 단위로 묶기

    private static final String AFTER_1 = "2단계 인증은 결제할 때만 요구한다.";
    private static final String AFTER_2 = "가입은 1분 안에 끝나야 한다.";
    private static final String MERGED = "1. 회원\n" + AFTER_1 + " " + AFTER_2 + "\n2. 결제\n카드로만 결제한다.";

    @Test
    void 같은_날_두_번째_승인은_오늘의_작은_버전에_이어서_반영한다() throws Exception {
        long r2 = requirement(2, R2_TEXT);
        long second = issue(2, "가입 시간", qa, null);
        link(second, r2);

        long v11 = decideFirstAndWait();
        decide(second, owner, change("APPROVED", r2, AFTER_2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedVersion").value("v1.1"));

        // 버전은 v1 · v1.1 두 개, 두 결정 모두 v1.1에 반영
        assertThat(versions()).containsExactly("v1", "v1.1");
        assertThat(jdbcTemplate.queryForList("SELECT applied_version_id FROM decisions WHERE issue_id IN (?, ?)",
                Long.class, issueId, second)).containsOnly(v11);
        assertThat(plain(v11)).isEqualTo(MERGED);
        assertThat(plain(versionId)).isEqualTo(SOURCE);
        // 같은 버전 원문을 고쳤으니 원문 번호 +1 (직접 추가 화면이 다시 불러오게)
        assertThat(jdbcTemplate.queryForObject("SELECT content_revision FROM document_versions WHERE document_version_id = ?",
                Integer.class, v11)).isEqualTo(1);

        // 요구사항 문장 · 위치는 같은 행에서 고침 (R-01은 위치만, R-02는 문장 · 위치)
        Map<String, Object> rev1 = revision(r1, v11);
        Map<String, Object> rev2 = revision(r2, v11);
        assertThat(rev1).containsEntry("text", AFTER_1);
        assertThat(rev2).containsEntry("text", AFTER_2);
        assertThat(MERGED.substring((Integer) rev1.get("start_offset"), (Integer) rev1.get("end_offset"))).isEqualTo(AFTER_1);
        assertThat(MERGED.substring((Integer) rev2.get("start_offset"), (Integer) rev2.get("end_offset"))).isEqualTo(AFTER_2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM requirement_revisions WHERE document_version_id = ?", Integer.class, v11)).isEqualTo(2);

        // 문장 표도 새 원문으로 다시 나뉨
        assertThat(jdbcTemplate.queryForList("SELECT text FROM document_sentences WHERE document_version_id = ? ORDER BY seq",
                String.class, v11)).contains(AFTER_1, AFTER_2).doesNotContain(R2_TEXT);
    }

    @Test
    void 오늘의_작은_버전에서_이슈가_나왔으면_다음_승인은_새_작은_버전을_만든다() throws Exception {
        long second = secondIssue();
        long v11 = decideFirstAndWait();
        jdbcTemplate.update("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, detected_version_id, created_at, updated_at)
                VALUES (?, 9, '재검사가 찾은 충돌', 'AI', 'POLICY', 'DISCUSSION', ?, now(), now())
                """, projectId, v11);

        decideSecondAndExpect(second, "v1.2");
        assertThat(plain(v11)).isEqualTo("1. 회원\n" + AFTER_1 + " " + R2_TEXT + "\n2. 결제\n카드로만 결제한다.");
    }

    @Test
    void 오늘의_작은_버전_태스크_갱신안을_처리했으면_다음_승인은_새_작은_버전을_만든다() throws Exception {
        long second = secondIssue();
        long v11 = decideFirstAndWait();
        jdbcTemplate.update("""
                INSERT INTO task_update_batches (project_id, trigger_type, status, created_at, trigger_version_id)
                VALUES (?, 'DECISION', 'APPLIED', now(), ?)
                """, projectId, v11);

        decideSecondAndExpect(second, "v1.2");
    }

    @Test
    void 다음_날_첫_승인은_새_작은_버전을_만든다() throws Exception {
        long second = secondIssue();
        long v11 = decideFirstAndWait();
        jdbcTemplate.update("UPDATE document_versions SET created_at = created_at - interval '1 day' WHERE document_version_id = ?",
                v11);

        decideSecondAndExpect(second, "v1.2");
    }

    @Test
    void 큰_버전_뒤_첫_승인은_새_작은_버전을_만든다() throws Exception {
        long second = secondIssue();
        long v11 = decideFirstAndWait();
        // 새 파일을 올려 분석까지 끝난 v2 (원문 · 요구사항 위치는 v1.1과 같게)
        long v2 = jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                SELECT project_id, 2, 0, 'UPLOAD', content, 'READY', created_by, now() FROM document_versions
                WHERE document_version_id = ? RETURNING document_version_id
                """, Long.class, v11);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset,
                                                   end_offset, embedding, created_at)
                SELECT requirement_id, ?, section_title, text, start_offset, end_offset, embedding, now()
                FROM requirement_revisions WHERE document_version_id = ?
                """, v2, v11);

        decideSecondAndExpect(second, "v2.1");
        assertThat(versions()).containsExactly("v1", "v1.1", "v2", "v2.1");
        assertThat(plain(v2)).isEqualTo(plain(v11));
    }

    @Test
    void 동시에_승인해도_버전_번호가_겹치지_않고_두_변경이_모두_남는다() throws Exception {
        long second = secondIssue();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = pool.submit(() -> decide(owner, change("APPROVED", r1, AFTER_1))
                    .andReturn().getResponse().getStatus());
            Future<Integer> other = pool.submit(() -> decide(second, owner, change("APPROVED", r2Of(second), AFTER_2))
                    .andReturn().getResponse().getStatus());
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(other.get(30, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }

        // 재검사가 끝나기 전에 겹치면 새 버전, 끝난 뒤면 같은 버전. 어느 쪽이든 최신 원문에 두 변경이 다 있음
        List<String> versions = versions();
        assertThat(versions).doesNotHaveDuplicates().startsWith("v1", "v1.1");
        long latest = jdbcTemplate.queryForObject("""
                SELECT document_version_id FROM document_versions WHERE project_id = ? ORDER BY major DESC, minor DESC LIMIT 1
                """, Long.class, projectId);
        assertThat(plain(latest)).isEqualTo(MERGED);
    }

    // 두 번째 이슈 (R-02에 걸림)
    private long secondIssue() {
        long r2 = requirement(2, R2_TEXT);
        long second = issue(2, "가입 시간", qa, null);
        link(second, r2);
        return second;
    }

    private long r2Of(long issueId) {
        return jdbcTemplate.queryForObject("SELECT requirement_id FROM issue_requirements WHERE issue_id = ?",
                Long.class, issueId);
    }

    // 첫 승인으로 v1.1을 만들고 재검사가 끝날 때까지 기다림
    private long decideFirstAndWait() throws Exception {
        decide(owner, change("APPROVED", r1, AFTER_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedVersion").value("v1.1"));
        waitForJobs(String.valueOf(projectId));
        return jdbcTemplate.queryForObject("SELECT applied_version_id FROM decisions WHERE issue_id = ?", Long.class,
                issueId);
    }

    private void decideSecondAndExpect(long second, String label) throws Exception {
        decide(second, owner, change("APPROVED", r2Of(second), AFTER_2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedVersion").value(label));
        long applied = jdbcTemplate.queryForObject("SELECT applied_version_id FROM decisions WHERE issue_id = ?",
                Long.class, second);
        assertThat(plain(applied)).isEqualTo(MERGED);
    }

    private List<String> versions() {
        return jdbcTemplate.queryForList("""
                SELECT CASE WHEN minor = 0 THEN 'v' || major ELSE 'v' || major || '.' || minor END
                FROM document_versions WHERE project_id = ? ORDER BY major, minor
                """, String.class, projectId);
    }

    @Test
    void 최신_버전_분석이_안_끝났거나_원문에서_못_찾으면_승인하지_않는다() throws Exception {
        jdbcTemplate.update("UPDATE document_versions SET status = 'ANALYZING' WHERE document_version_id = ?", versionId);
        decide(owner, change("APPROVED", r1, "바꾼 문장")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_ANALYZED"));
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY' WHERE document_version_id = ?", versionId);

        jdbcTemplate.update("UPDATE requirement_revisions SET start_offset = NULL, end_offset = NULL WHERE requirement_id = ?", r1);
        decide(owner, change("APPROVED", r1, "바꾼 문장")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("R-01 문장을 최신 기획서에서 찾을 수 없어")));

        assertThat(issueStatus(issueId)).isEqualTo("DISCUSSION");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM decisions WHERE issue_id = ?", Integer.class, issueId))
                .isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM document_versions WHERE project_id = ?", Integer.class,
                projectId)).isEqualTo(1);
    }

    @Test
    void 임베딩이_실패해도_반영하고_바뀐_문장의_임베딩만_비운다() throws Exception {
        when(embeddingClient.embed(anyList())).thenThrow(new AiCallException("임베딩 호출 실패"));

        decide(owner, change("APPROVED", r1, "2단계 인증은 결제할 때만 요구한다."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedVersion").value("v1.1"));
        long newVersion = jdbcTemplate.queryForObject("SELECT applied_version_id FROM decisions WHERE issue_id = ?",
                Long.class, issueId);
        assertThat(revision(r1, newVersion)).containsEntry("first_dim", null);
    }

    // ---- TEAM-20 홈: 결정할 이슈 · 나에게 온 의견 요청

    @Test
    void 관리자_홈에_결정할_이슈를_기한이_가까운_순으로_3개까지_보여준다() throws Exception {
        long due = issue(2, "오늘 마감", owner, today());
        issue(3, "기한 없음", owner, null);
        issue(4, "다음 주", owner, today().plusDays(7));
        long decided = issue(5, "이미 결정", owner, today().minusDays(1));
        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", decided);
        long requestId = opinionRequest(issueId);
        opinion(requestId, designer, "의견");
        opinion(requestId, developer, null);
        option(issueId);

        home(owner)
                .andExpect(jsonPath("$.data.headline.kind").value("DEADLINE_TODAY"))
                .andExpect(jsonPath("$.data.headline.count").value(1))
                .andExpect(jsonPath("$.data.issuesToDecide[*].label", contains("I-02", "I-01", "I-04")))
                .andExpect(jsonPath("$.data.issuesToDecide[0].issueId").value(due))
                .andExpect(jsonPath("$.data.issuesToDecide[1].title").value("가입 30초 ↔ 2단계 인증"))
                .andExpect(jsonPath("$.data.issuesToDecide[1].options").value(1))
                .andExpect(jsonPath("$.data.issuesToDecide[1].answeredOpinions").value(1))
                .andExpect(jsonPath("$.data.issuesToDecide[1].requestedOpinions").value(2))
                .andExpect(jsonPath("$.data.issuesToDecide[1].blockedTasks").value(0));

        // 오늘 마감이 없으면 새 의견(안 읽은 의견 답 알림) → 결정할 이슈 수
        jdbcTemplate.update("UPDATE issues SET deadline = NULL WHERE issue_id = ?", due);
        jdbcTemplate.update("""
                INSERT INTO notifications (user_id, team_id, type, payload, created_at)
                VALUES (?, ?, 'OPINION_ANSWERED', CAST(? AS jsonb), now())
                """, owner.getId(), teamId, "{\"projectId\": " + projectId + "}");
        home(owner).andExpect(jsonPath("$.data.headline.kind").value("NEW_OPINIONS"))
                .andExpect(jsonPath("$.data.headline.count").value(1));
        jdbcTemplate.update("UPDATE notifications SET read_at = now() WHERE user_id = ?", owner.getId());
        home(owner).andExpect(jsonPath("$.data.headline.kind").value("UNDECIDED"))
                .andExpect(jsonPath("$.data.headline.count").value(4));

        home(qa).andExpect(jsonPath("$.data.issuesToDecide").doesNotExist());
    }

    @Test
    void 홈에_결정_전_이슈의_나에게_온_의견_요청을_안_쓴_것부터_보여준다() throws Exception {
        long second = issue(2, "취소 정책", owner, null);
        long answeredRequest = opinionRequest(second);
        opinion(answeredRequest, qa, "답함");
        long pendingRequest = opinionRequest(issueId);
        opinion(pendingRequest, qa, null);
        long decided = issue(3, "결정된 이슈", owner, null);
        opinion(opinionRequest(decided), qa, null);
        jdbcTemplate.update("UPDATE issues SET status = 'REJECTED' WHERE issue_id = ?", decided);

        home(qa)
                .andExpect(jsonPath("$.data.headline.kind").value("OPINION_REQUESTED"))
                .andExpect(jsonPath("$.data.headline.count").value(1))
                .andExpect(jsonPath("$.data.myOpinionRequests[*].label", contains("I-01", "I-02")))
                .andExpect(jsonPath("$.data.myOpinionRequests[0].requester").value("한서윤"))
                .andExpect(jsonPath("$.data.myOpinionRequests[0].deadline").value(today().plusDays(2).toString()))
                .andExpect(jsonPath("$.data.myOpinionRequests[0].answered").value(false))
                .andExpect(jsonPath("$.data.myOpinionRequests[1].answered").value(true));

        // 결정되면 목록에서 빠지고, 결정 완료 알림이 오면 제목이 기획 변경으로
        decide(owner, change("APPROVED", r1, "2단계 인증은 결제할 때만 요구한다.")).andExpect(status().isOk());
        home(qa)
                .andExpect(jsonPath("$.data.headline.kind").value("PLAN_CHANGED"))
                .andExpect(jsonPath("$.data.myOpinionRequests[*].label", contains("I-02")))
                .andExpect(jsonPath("$.data.changeNotice.label").value("I-01"))
                .andExpect(jsonPath("$.data.changeNotice.text").value("2단계 인증은 결제할 때만 요구한다."));
    }

    private ResultActions decide(User user, String body) throws Exception {
        return decide(issueId, user, body);
    }

    private ResultActions decide(long issueId, User user, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/issues/" + issueId + "/decision")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String change(String result, long requirementId, String afterText) {
        return """
                {"result": "%s", "reason": "이유", "changes": [{"requirementId": %d, "afterText": "%s"}]}
                """.formatted(result, requirementId, afterText);
    }

    private ResultActions home(User user) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/" + projectId + "/home").header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    // 원문에 같은 문장이 있으면 그 위치로, 없으면 위치 없이
    private long requirement(int reqNo, String text) {
        long id = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority_confirmed, created_via, created_at)
                VALUES (?, ?, '{POLICY}', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId, reqNo);
        int start = plain(versionId).indexOf(text);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset,
                                                   end_offset, embedding, created_at)
                VALUES (?, ?, '1. 회원', ?, ?, ?, CAST(? AS vector), now())
                """, id, versionId, text, start < 0 ? null : start, start < 0 ? null : start + text.length(),
                vectorLiteral(vector(0.1f)));
        return id;
    }

    private String plain(long versionId) {
        String content = jdbcTemplate.queryForObject(
                "SELECT content::text FROM document_versions WHERE document_version_id = ?", String.class, versionId);
        return DocumentSegmenter.segment(content, "반찬앱", objectMapper).plainText();
    }

    private static float[] vector(float value) {
        float[] vector = new float[OpenAiEmbeddingClient.DIMENSIONS];
        java.util.Arrays.fill(vector, value);
        return vector;
    }

    private static String vectorLiteral(float[] vector) {
        StringBuilder literal = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            literal.append(i == 0 ? "" : ",").append(vector[i]);
        }
        return literal.append(']').toString();
    }

    private long issue(int issueNo, String title, User requester, LocalDate deadline) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, requester_id, deadline,
                                    created_at, updated_at)
                VALUES (?, ?, ?, 'MANUAL', 'POLICY', 'DISCUSSION', ?, ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, issueNo, title, requester.getId(), deadline);
    }

    private void link(long issueId, long requirementId) {
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", issueId, requirementId);
    }

    private long option(long issueId) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issue_options (issue_id, order_no, title, pros, cons)
                VALUES (?, 1, '2단계 인증은 결제할 때만', '{가입이 빨라져요}', '{도용 위험이 남아요}') RETURNING issue_option_id
                """, Long.class, issueId);
    }

    private long opinionRequest(long issueId) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO opinion_requests (issue_id, requested_by, content, deadline, created_at)
                VALUES (?, ?, '어떻게 생각하세요?', ?, now()) RETURNING opinion_request_id
                """, Long.class, issueId, owner.getId(), today().plusDays(2));
    }

    // body가 null이면 요청만 받고 아직 안 쓴 의견
    private void opinion(long requestId, User by, String body) {
        jdbcTemplate.update("""
                INSERT INTO opinions (opinion_request_id, user_id, body, answered_at)
                VALUES (?, ?, ?, CASE WHEN CAST(? AS text) IS NULL THEN NULL ELSE now() END)
                """, requestId, by.getId(), body, body);
    }

    private Map<String, Object> revision(long requirementId, long versionId) {
        return jdbcTemplate.queryForMap("""
                SELECT text, section_title, start_offset, end_offset, CAST((embedding::real[])[1] AS real) AS first_dim
                FROM requirement_revisions WHERE requirement_id = ? AND document_version_id = ?
                """, requirementId, versionId);
    }

    private String issueStatus(long issueId) {
        return jdbcTemplate.queryForObject("SELECT status FROM issues WHERE issue_id = ?", String.class, issueId);
    }

    // 받은 결정 완료 알림의 안내 문장 (받은 순)
    private List<String> notified(User user) {
        return jdbcTemplate.queryForList("""
                SELECT payload ->> 'text' FROM notifications WHERE user_id = ? AND type = 'DECISION_DONE'
                ORDER BY notification_id
                """, String.class, user.getId());
    }

    private static LocalDate today() {
        return LocalDate.now(KstTime.ZONE);
    }

    private User member(String localPart, String name, String job, boolean admin) {
        User user = user(localPart, name);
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

    // 비동기 재검사가 끝난 뒤 지움 (도는 중에 지우면 작업이 실패 로그를 남김)
    private void waitForJobs(String projects) {
        for (int i = 0; i < 50; i++) {
            Integer running = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai_jobs WHERE project_id IN ("
                    + projects + ") AND status IN ('QUEUED', 'RUNNING')", Integer.class);
            if (running == null || running == 0) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
