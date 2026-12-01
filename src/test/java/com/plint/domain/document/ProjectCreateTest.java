package com.plint.domain.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "storage.local-dir=build/test-storage")
class ProjectCreateTest {

    private static final String DOMAIN = "@doc.test.plint";
    private static final Path STORAGE = Path.of("build/test-storage");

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

    private User owner;
    private long teamId;

    // 대표(기획 직무)가 만든 팀
    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = objectMapper.readTree(mockMvc.perform(post("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"그로서리랩\"}"))
                .andReturn().getResponse().getContentAsString()).get("data").get("teamId").asLong();
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM document_versions WHERE project_id IN (SELECT project_id FROM projects WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void PDF를_올리면_프로젝트와_v1을_만들고_글자를_추출한다() throws Exception {
        JsonNode data = data(create(owner, "새벽배송 앱", pdf("Order cancel is allowed until 2 hours before pickup."), null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.projectId").isNumber())
                .andExpect(jsonPath("$.data.version").value("v1"))
                .andExpect(jsonPath("$.data.status").value("EXTRACTED"))
                .andExpect(jsonPath("$.data.extractionChecks").value(0))
                .andExpect(jsonPath("$.data.next").value("ANALYZE")));

        Map<String, Object> version = jdbcTemplate.queryForMap(
                "SELECT source, file_name, file_key, content::text AS content, major, minor FROM document_versions WHERE document_version_id = ?",
                data.get("versionId").asLong());
        assertThat(version.get("source")).isEqualTo("UPLOAD");
        assertThat(version.get("file_name")).isEqualTo("plan.pdf");
        assertThat((String) version.get("content")).contains("\"type\": \"doc\"")
                .contains("Order cancel is allowed until 2 hours before pickup.");
        assertThat(Files.exists(STORAGE.resolve((String) version.get("file_key")))).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT name FROM projects WHERE project_id = ?", String.class,
                data.get("projectId").asLong())).isEqualTo("새벽배송 앱");
    }

    @Test
    void 붙여넣은_글로도_만들_수_있다() throws Exception {
        long versionId = data(create(owner, "새벽배송 앱", null, "1. 개요\n\n결제 후 2시간 안에 취소할 수 있다.")
                .andExpect(status().isCreated())).get("versionId").asLong();

        Map<String, Object> version = jdbcTemplate.queryForMap(
                "SELECT source, file_key, content::text AS content FROM document_versions WHERE document_version_id = ?", versionId);
        assertThat(version.get("source")).isEqualTo("PASTE");
        assertThat(version.get("file_key")).isNull();
        assertThat((String) version.get("content")).contains("결제 후 2시간 안에 취소할 수 있다.");
    }

    @Test
    void 글에_섞인_NUL_문자는_빼고_저장한다() throws Exception {
        long versionId = data(create(owner, "앱", null, "결제\u0000 취소")
                .andExpect(status().isCreated())).get("versionId").asLong();

        assertThat(jdbcTemplate.queryForObject("SELECT content::text FROM document_versions WHERE document_version_id = ?",
                String.class, versionId)).contains("결제 취소");
    }

    @Test
    void multipart가_아닌_요청은_415() throws Exception {
        mockMvc.perform(post("/api/v1/teams/" + teamId + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"앱\"}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("COMMON_415_UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void 파일과_글을_둘_다_보내거나_둘_다_없으면_400() throws Exception {
        create(owner, "앱", pdf("text"), "글")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
        create(owner, "앱", null, null).andExpect(status().isBadRequest());
    }

    @Test
    void PDF가_아니면_415() throws Exception {
        MockMultipartFile notPdf = new MockMultipartFile("file", "plan.pdf", "application/pdf",
                "hello".getBytes(StandardCharsets.UTF_8));

        create(owner, "앱", notPdf, null)
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_415_NOT_PDF"));
    }

    @Test
    void 글자가_없는_스캔본은_422() throws Exception {
        create(owner, "앱", pdf(null), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DOC_422_PDF_NO_TEXT"));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM projects WHERE team_id = ?", Long.class, teamId))
                .isZero();
    }

    @Test
    void 암호가_걸린_PDF는_422() throws Exception {
        create(owner, "앱", encryptedPdf(), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DOC_422_PDF_ENCRYPTED"));
    }

    @Test
    void 관리자_기획자만_만들_수_있다() throws Exception {
        User planner = user("planner", "기획 제안자");
        addMember(planner, false, "PLANNER");
        User developerAdmin = user("dev", "개발 관리자");
        addMember(developerAdmin, true, "BACKEND");

        create(planner, "앱", null, "글").andExpect(status().isForbidden());
        create(developerAdmin, "앱", null, "글")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
    }

    @Test
    void 프로젝트_이름은_1자에서_100자() throws Exception {
        create(owner, " ", null, "글").andExpect(status().isBadRequest());
        create(owner, "가".repeat(101), null, "글").andExpect(status().isBadRequest());
    }

    @Test
    void 같은_팀에_같은_이름의_프로젝트는_만들_수_없다() throws Exception {
        create(owner, "새벽배송 앱", null, "글").andExpect(status().isCreated());

        // 앞뒤 공백 · 대소문자만 다른 이름도 같은 이름
        create(owner, "  새벽배송 앱 ", null, "글")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROJECT_409_NAME_DUPLICATED"));
        create(owner, "Dawn", null, "글").andExpect(status().isCreated());
        create(owner, "dawn", null, "글").andExpect(status().isConflict());
    }

    @Test
    void 숨긴_프로젝트와_이름이_같아도_막고_삭제한_프로젝트와는_같아도_된다() throws Exception {
        long hidden = data(create(owner, "숨긴 앱", null, "글").andExpect(status().isCreated())).get("projectId").asLong();
        long deleted = data(create(owner, "지운 앱", null, "글").andExpect(status().isCreated())).get("projectId").asLong();
        jdbcTemplate.update("UPDATE projects SET hidden_at = now() WHERE project_id = ?", hidden);
        jdbcTemplate.update("UPDATE projects SET deleted_at = now() WHERE project_id = ?", deleted);

        create(owner, "숨긴 앱", null, "글").andExpect(status().isConflict());
        create(owner, "지운 앱", null, "글").andExpect(status().isCreated());
    }

    @Test
    void 기획서_없이_만들고_나중에_올리면_v1이_된다() throws Exception {
        long projectId = data(createEmpty(owner, "  빈 앱 ")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("빈 앱"))
                .andExpect(jsonPath("$.data.latestVersion").isEmpty())
                .andExpect(jsonPath("$.data.hidden").value(false))).get("projectId").asLong();
        assertThat(versionCount(projectId)).isZero();

        JsonNode version = data(mockMvc.perform(multipart("/api/v1/projects/" + projectId + "/versions")
                        .file(pdf("Order cancel is allowed."))
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.version").value("v1"))
                .andExpect(jsonPath("$.data.next").value("ANALYZE")));
        String fileKey = jdbcTemplate.queryForObject(
                "SELECT file_key FROM document_versions WHERE document_version_id = ?", String.class,
                version.get("versionId").asLong());
        assertThat(Files.exists(STORAGE.resolve(fileKey))).isTrue();

        // v1 분석 전에 한 번 더 올리면 막음
        mockMvc.perform(multipart("/api/v1/projects/" + projectId + "/versions").param("text", "글")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_ANALYZED"));
        assertThat(versionCount(projectId)).isEqualTo(1);
    }

    @Test
    void 빈_프로젝트의_첫_기획서도_거를_PDF는_거르고_버전을_만들지_않는다() throws Exception {
        long projectId = data(createEmpty(owner, "빈 앱")).get("projectId").asLong();

        mockMvc.perform(multipart("/api/v1/projects/" + projectId + "/versions").file(pdf(null))
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isUnprocessableContent());
        assertThat(versionCount(projectId)).isZero();
    }

    @Test
    void 빈_프로젝트도_이름과_권한을_확인한다() throws Exception {
        User planner = user("planner", "기획 제안자");
        addMember(planner, false, "PLANNER");
        User developerAdmin = user("dev", "개발 관리자");
        addMember(developerAdmin, true, "BACKEND");

        createEmpty(planner, "앱").andExpect(status().isForbidden());
        createEmpty(developerAdmin, "앱").andExpect(status().isForbidden());
        createEmpty(owner, " ").andExpect(status().isBadRequest());
        createEmpty(owner, "가".repeat(101)).andExpect(status().isBadRequest());

        createEmpty(owner, "Dawn").andExpect(status().isCreated());
        createEmpty(owner, " dawn ").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROJECT_409_NAME_DUPLICATED"));
        create(owner, "dawn", null, "글").andExpect(status().isConflict());
    }

    private ResultActions createEmpty(User user, String name) throws Exception {
        return mockMvc.perform(post("/api/v1/teams/" + teamId + "/projects/empty")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("name", name))));
    }

    private long versionCount(long projectId) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM document_versions WHERE project_id = ?", Long.class,
                projectId);
    }

    // text가 null이면 글자 없는 페이지 (스캔본처럼)
    private MockMultipartFile pdf(String text) throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            if (text != null) {
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    stream.newLineAtOffset(50, 700);
                    stream.showText(text);
                    stream.endText();
                }
            }
            document.save(out);
            return new MockMultipartFile("file", "plan.pdf", "application/pdf", out.toByteArray());
        }
    }

    private MockMultipartFile encryptedPdf() throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", "user", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            document.save(out);
            return new MockMultipartFile("file", "secret.pdf", "application/pdf", out.toByteArray());
        }
    }

    private ResultActions create(User user, String name, MockMultipartFile file, String text) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/v1/teams/" + teamId + "/projects");
        if (file != null) {
            request.file(file);
        }
        request.param("name", name);
        if (text != null) {
            request.param("text", text);
        }
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }

    private void addMember(User user, boolean isAdmin, String job) {
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, ?, false, 'ACTIVE', now(), now()) RETURNING team_member_id
                """, Long.class, teamId, user.getId(), isAdmin);
        jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, ?)", memberId, job);
    }

    private String bearer(User user) {
        return "Bearer " + jwtTokenProvider.createAccessToken(user.getId());
    }
}
