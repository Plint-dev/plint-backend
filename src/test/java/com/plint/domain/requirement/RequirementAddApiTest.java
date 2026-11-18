package com.plint.domain.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.HashMap;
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

import com.plint.domain.requirement.repository.RequirementWriteRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 원문에서 요구사항 추가 (REQ-04) · 사전 충돌 검사 (REQ-05) · 되돌리기 (REQ-06). 임베딩 · Claude는 목.
 * v1에 R-01이 있고, 새 문장 임베딩은 R-01과 같은 방향이라 늘 R-01이 가까운 요구사항으로 잡힘
 */
@SpringBootTest
@AutoConfigureMockMvc
class RequirementAddApiTest {

    private static final String DOMAIN = "@reqadd.test.plint";
    private static final String CONFLICT = "회원가입 시 휴대폰 본인인증을 필수로 한다.";
    private static final String OK = "주문 취소는 배송 전까지 가능하다.";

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
    private User developer;
    private long teamId;
    private long projectId;
    private long v1;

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
                .param("text", "2. 회원\n회원가입은 30초 이내에 완료할 수 있어야 한다.\n주문 취소는 배송 전까지 가능하다.")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))));
        projectId = created.get("projectId").asLong();
        v1 = created.get("versionId").asLong();
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY', created_at = now() - interval '2 days' "
                + "WHERE document_version_id = ?", v1);
        developer = member("dev", "박도현", "FRONTEND");

        long r1 = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                VALUES (?, 1, '{POLICY}', 'MUST', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset,
                                                   end_offset, embedding, created_at)
                VALUES (?, ?, '2. 회원', '회원가입은 30초 이내에 완료할 수 있어야 한다.', 6, 32, CAST(? AS vector), now())
                """, r1, v1, RequirementWriteRepository.vectorLiteral(vector()));

        when(embeddingClient.embed(anyList())).thenReturn(List.of(vector()));
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong()))
                .thenReturn("{\"conflict\": false, \"requirement\": \"\", \"reason\": \"\"}");
        when(claudeClient.askJson(anyString(), contains(CONFLICT), anyMap(), anyLong()))
                .thenReturn("{\"conflict\": true, \"requirement\": \"R-01\", \"reason\": \"가입 시간 목표와 부딪혀요\"}");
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
            jdbcTemplate.update("DELETE FROM ai_jobs WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM task_update_batches WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN (" + requirements + ")");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM document_sentences WHERE document_version_id IN (" + versions + ")");
            jdbcTemplate.update("DELETE FROM document_chunks WHERE document_version_id IN (" + versions + ")");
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
    void 사전_검사는_가까운_요구사항과_충돌을_판정하고_추가할_때_결과를_다시_쓴다() throws Exception {
        precheck(CONFLICT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.conflict").value(true))
                .andExpect(jsonPath("$.data.with.label").value("R-01"))
                .andExpect(jsonPath("$.data.with.text").value("회원가입은 30초 이내에 완료할 수 있어야 한다."))
                .andExpect(jsonPath("$.data.reason").value("가입 시간 목표와 부딪혀요"));
        precheck(OK)
                .andExpect(jsonPath("$.data.conflict").value(false))
                .andExpect(jsonPath("$.data.with").doesNotExist());

        add(v1, CONFLICT, owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REQ_409_CONFLICT"));
        verify(claudeClient, times(1)).askJson(anyString(), contains(CONFLICT), anyMap(), anyLong());
        verify(embeddingClient, times(2)).embed(anyList());

        precheck("").andExpect(status().isBadRequest());
        precheck(OK, developer).andExpect(status().isForbidden());
    }

    @Test
    void 추가하면_그날의_작은_버전에_들어가고_3초_안에_되돌린다() throws Exception {
        JsonNode first = data(add(v1, OK, owner).andExpect(status().isCreated()));
        assertThat(first.get("label").asString()).isEqualTo("R-02");
        assertThat(first.get("version").asString()).isEqualTo("v1.1");
        assertThat(first.get("undoUntil").asString()).endsWith("+09:00");
        long v11 = first.get("versionId").asLong();
        assertThat(jdbcTemplate.queryForObject("SELECT source FROM document_versions WHERE document_version_id = ?",
                String.class, v11)).isEqualTo("MANUAL_ADD");
        assertThat(jdbcTemplate.queryForList("""
                SELECT r.req_no FROM requirement_revisions rr JOIN requirements r ON r.requirement_id = rr.requirement_id
                WHERE rr.document_version_id = ? ORDER BY r.req_no
                """, Integer.class, v11)).containsExactly(1, 2);
        assertThat(jdbcTemplate.queryForObject("SELECT add_reason FROM requirements WHERE requirement_id = ?",
                String.class, first.get("requirementId").asLong())).isEqualTo("취소 기준이 빠져 있어서");

        // 앞 버전으로는 추가 못 함, 같은 날 두 번째 추가는 같은 버전에
        add(v1, "배송 전 취소는 전액 환불한다.", owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_LATEST_VERSION"));
        JsonNode second = data(add(v11, "배송 전 취소는 전액 환불한다.", owner).andExpect(status().isCreated()));
        assertThat(second.get("label").asString()).isEqualTo("R-03");
        assertThat(second.get("versionId").asLong()).isEqualTo(v11);

        // 되돌리기: 두 번째는 요구사항만, 첫 번째까지 되돌리면 버전도 지움
        undo(second.get("requirementId").asLong()).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM requirements WHERE project_id = ?",
                Integer.class, projectId)).isEqualTo(2);
        undo(first.get("requirementId").asLong()).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM document_versions WHERE project_id = ?",
                Integer.class, projectId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM requirements WHERE project_id = ?",
                Integer.class, projectId)).isEqualTo(1);
    }

    @Test
    void 되돌리기는_3초가_지나거나_AI가_뽑은_요구사항이면_막는다() throws Exception {
        long added = data(add(v1, OK, owner)).get("requirementId").asLong();
        jdbcTemplate.update("UPDATE requirements SET created_at = now() - interval '10 seconds' WHERE requirement_id = ?",
                added);
        undo(added).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQ_409_UNDO_EXPIRED"));
        long aiExtracted = jdbcTemplate.queryForObject("SELECT requirement_id FROM requirements WHERE project_id = ? "
                + "AND req_no = 1", Long.class, projectId);
        undo(aiExtracted).andExpect(status().isConflict());
        undo(999999999L).andExpect(status().isNotFound());

        add(v1, OK, developer).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/projects/" + projectId + "/requirements")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\": 1, \"start\": 0, \"end\": 5, \"text\": \"문장\", \"reason\": \"이유\", "
                                + "\"fields\": [\"ETC\"]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 원문을_받은_뒤_같은_버전_원문이_고쳐졌으면_409_번호가_없으면_400() throws Exception {
        long v11 = data(add(v1, OK, owner).andExpect(status().isCreated())).get("versionId").asLong();
        mockMvc.perform(get("/api/v1/versions/" + v11).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contentRevision").value(0));

        // 화면이 번호 0으로 원문을 받은 뒤, 같은 날 결정이 v1.1 원문을 이어서 고침 (번호 +1)
        jdbcTemplate.update("UPDATE document_versions SET content_revision = content_revision + 1 "
                + "WHERE document_version_id = ?", v11);
        add(v11, "배송 전 취소는 전액 환불한다.", owner, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REQ_409_CONTENT_CHANGED"))
                .andExpect(jsonPath("$.message").value("다른 사람이 기획서를 고쳤어요. 다시 불러와 주세요."));

        // 다시 불러온 번호로는 추가됨
        mockMvc.perform(get("/api/v1/versions/" + v11).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(jsonPath("$.data.contentRevision").value(1));
        add(v11, "배송 전 취소는 전액 환불한다.", owner, 1).andExpect(status().isCreated());

        // 번호를 안 보내면 400
        add(v11, "배송 후 취소는 배송비를 뺀다.", owner, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("contentRevision")));
    }

    private ResultActions precheck(String text) throws Exception {
        return precheck(text, owner);
    }

    private ResultActions precheck(String text, User user) throws Exception {
        return mockMvc.perform(post("/api/v1/projects/" + projectId + "/requirements/precheck")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("text", text))));
    }

    // contentRevision은 지금 DB 값 (화면이 방금 원문을 받은 것처럼)
    private ResultActions add(long versionId, String text, User user) throws Exception {
        return add(versionId, text, user, jdbcTemplate.queryForObject(
                "SELECT content_revision FROM document_versions WHERE document_version_id = ?", Integer.class, versionId));
    }

    private ResultActions add(long versionId, String text, User user, Integer contentRevision) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("versionId", versionId, "start", 33,
                "end", 50, "text", text, "reason", "취소 기준이 빠져 있어서", "fields", List.of("POLICY")));
        if (contentRevision != null) {
            body.put("contentRevision", contentRevision);
        }
        return mockMvc.perform(post("/api/v1/projects/" + projectId + "/requirements")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions undo(long requirementId) throws Exception {
        return mockMvc.perform(delete("/api/v1/requirements/" + requirementId)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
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
