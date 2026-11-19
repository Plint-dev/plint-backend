package com.plint.domain.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 표 · 2단 추출 확인 항목 만들기 (DOC-01), 확인 · 원문 수정 (DOC-05), 파일 다시 올리기 (DOC-06)
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "storage.local-dir=build/test-storage")
class VersionEditTest {

    private static final String DOMAIN = "@edit.test.plint";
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

    // 분석까지 가는 테스트에서 실제 AI를 부르지 않게
    @MockitoBean
    private ClaudeClient claudeClient;

    @MockitoBean
    private OpenAiEmbeddingClient embeddingClient;

    private User owner;
    private long teamId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = data(mockMvc.perform(post("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"))).get("teamId").asLong();
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn("{\"requirements\": []}");
        when(embeddingClient.embed(anyList())).thenReturn(List.of());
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
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 표가_있는_PDF를_올리면_확인_항목을_만들고_추출_확인으로_보낸다() throws Exception {
        JsonNode created = data(create(tablePdf())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.extractionChecks").value(1))
                .andExpect(jsonPath("$.data.next").value("EXTRACTION_CHECK")));

        JsonNode content = content(created.get("versionId").asLong());
        JsonNode check = content.path("attrs").path("extractionChecks").get(0);
        assertThat(check.path("index").asInt()).isEqualTo(1);
        assertThat(check.path("kind").asString()).isEqualTo("TABLE");
        assertThat(check.path("originalPage").asInt()).isEqualTo(1);
        assertThat(check.path("status").asString()).isEqualTo("PENDING");
        assertThat(paragraphs(content, 1)).containsExactly("Plan | Basic | Pro", "Price | 9900 | 19900");
        assertThat(paragraphs(content, null)).contains("Monthly plans for the side dish app.", "Prices exclude VAT.");
    }

    @Test
    void 붙여넣은_글에서_표가_풀린_구간은_키_값으로_합쳐_확인_항목으로_보낸다() throws Exception {
        JsonNode created = data(createText(BLOOM)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.extractionChecks").value(1))
                .andExpect(jsonPath("$.data.next").value("EXTRACTION_CHECK")));
        long versionId = created.get("versionId").asLong();

        JsonNode content = content(versionId);
        assertThat(paragraphs(content, 1)).containsExactly(
                "버전: 1.3",
                "작성일: 1.0 2026-10-22 / 1.1 2026-10-29 / 1.3 2026-11-12",
                "상태: 1.3 정리본. 개발 착수 전 검토용",
                "기준 플랫폼: 모바일(iOS·Android) 앱 우선",
                "웹 대응: 2차 오픈 때 반응형 웹 제공");
        assertThat(paragraphs(content, null)).containsExactly("BLOOM 기획서 v1.3", "1. 개요",
                "BLOOM은 꽃 정기 구독 앱이다.", "사용자는 매주 받을 꽃을 고를 수 있다.");

        getVersion(versionId)
                .andExpect(jsonPath("$.data.extractionChecks[0].kind").value("TABLE"))
                .andExpect(jsonPath("$.data.extractionChecks[0].originalPage").doesNotExist())
                .andExpect(jsonPath("$.data.extractionChecks[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.extractionChecks[0].originalText").value(
                        "항목\n내용\n버전\n1.3\n작성일\n1.0 2026-10-22 / 1.1 2026-10-29 / 1.3 2026-11-12\n상태\n"
                                + "1.3 정리본. 개발 착수 전 검토용\n기준 플랫폼\n모바일(iOS·Android) 앱 우선\n"
                                + "웹 대응\n2차 오픈 때 반응형 웹 제공"));
    }

    @Test
    void 분석에서_빼면_원문에는_남고_문장_표와_AI_입력에서_빠진다() throws Exception {
        long versionId = data(createText(BLOOM)).get("versionId").asLong();

        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"EXCLUDE\"}]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EXTRACTED"))
                .andExpect(jsonPath("$.data.remainingChecks").value(0));
        assertThat(paragraphs(content(versionId), 1)).hasSize(5);
        getVersion(versionId)
                .andExpect(jsonPath("$.data.extractionChecks[0].status").value("EXCLUDED"))
                .andExpect(jsonPath("$.data.extractionChecks[0].textStart").isNumber());

        // 다시 넣으면 확인 전으로
        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"INCLUDE\"}]}")
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.remainingChecks").value(1));
        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"EXCLUDE\"}]}");

        mockMvc.perform(post("/api/v1/versions/" + versionId + "/analyze").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isAccepted());
        waitForAnalysis(versionId);

        List<String> sentences = jdbcTemplate.queryForList(
                "SELECT text FROM document_sentences WHERE document_version_id = ? ORDER BY seq", String.class, versionId);
        assertThat(sentences).containsExactly("BLOOM 기획서 v1.3", "BLOOM은 꽃 정기 구독 앱이다.", "사용자는 매주 받을 꽃을 고를 수 있다.");
        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(claudeClient, atLeastOnce()).askJson(anyString(), prompts.capture(), anyMap(), anyLong());
        assertThat(prompts.getAllValues()).noneMatch(prompt -> prompt.contains("웹 대응") || prompt.contains("기준 플랫폼"));
    }

    @Test
    void 분석에서_빼지_않은_표는_행마다_한_문장이_된다() throws Exception {
        long versionId = data(createText(BLOOM)).get("versionId").asLong();
        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"CONFIRM\"}]}");

        mockMvc.perform(post("/api/v1/versions/" + versionId + "/analyze").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isAccepted());
        waitForAnalysis(versionId);

        List<String> sentences = jdbcTemplate.queryForList(
                "SELECT text FROM document_sentences WHERE document_version_id = ? ORDER BY seq", String.class, versionId);
        assertThat(sentences).contains("버전: 1.3", "웹 대응: 2차 오픈 때 반응형 웹 제공", "기준 플랫폼: 모바일(iOS·Android) 앱 우선");
    }

    @Test
    void 표_항목이_확인_전이면_force여도_분석을_시작할_수_없다() throws Exception {
        long pasted = data(createText(BLOOM)).get("versionId").asLong();
        analyze(pasted, "{\"force\": true}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_TABLE_CHECK_PENDING"))
                .andExpect(jsonPath("$.message").value("표로 보이는 구간을 확인해 주세요."));
        analyze(pasted, "{}").andExpect(jsonPath("$.code").value("DOC_409_TABLE_CHECK_PENDING"));

        long pdf = data(create(tablePdf())).get("versionId").asLong();
        analyze(pdf, "{\"force\": true}").andExpect(jsonPath("$.code").value("DOC_409_TABLE_CHECK_PENDING"));
    }

    @Test
    void 표_항목을_처리하면_분석을_시작한다() throws Exception {
        long versionId = data(createText(BLOOM)).get("versionId").asLong();
        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"EXCLUDE\"}]}");

        analyze(versionId, "{}").andExpect(status().isAccepted());
        waitForAnalysis(versionId);
    }

    @Test
    void 표가_아닌_항목은_force로_넘길_수_있다() throws Exception {
        long versionId = data(create(twoColumnPdf())).get("versionId").asLong();

        analyze(versionId, "{}").andExpect(jsonPath("$.code").value("DOC_409_EXTRACTION_REMAINING"));
        analyze(versionId, "{\"force\": true}").andExpect(status().isAccepted());
        waitForAnalysis(versionId);
    }

    @Test
    void 두_단으로_된_PDF는_왼쪽_단부터_다시_읽고_확인_항목을_만든다() throws Exception {
        JsonNode created = data(create(twoColumnPdf())
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.extractionChecks").value(1)));

        JsonNode content = content(created.get("versionId").asLong());
        assertThat(content.path("attrs").path("extractionChecks").get(0).path("kind").asString()).isEqualTo("TWO_COLUMN");
        List<String> lines = paragraphs(content, 1);
        assertThat(lines).hasSize(10);
        assertThat(lines.subList(0, 5)).allSatisfy(line -> assertThat(line).startsWith("Left column"));
        assertThat(lines.subList(5, 10)).allSatisfy(line -> assertThat(line).startsWith("Right column"));
    }

    @Test
    void 보이는_영역이_페이지보다_좁아도_보이는_영역_기준으로_2단을_찾는다() throws Exception {
        List<Text> texts = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            texts.add(new Text(50, 720 - i * 20, "Left column line " + i + " text"));
            texts.add(new Text(330, 720 - i * 20, "Right column line " + i + " text"));
        }
        // 페이지(MediaBox)는 두 배로 넓고 보이는 영역(CropBox)만 보통 크기
        PDRectangle media = new PDRectangle(PDRectangle.LETTER.getWidth() * 2, PDRectangle.LETTER.getHeight());

        create(pdf(texts, media, PDRectangle.LETTER))
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.extractionChecks").value(1));
    }

    @Test
    void 표_없는_PDF와_붙여넣은_글은_바로_분석으로_보낸다() throws Exception {
        create(simplePdf())
                .andExpect(jsonPath("$.data.status").value("EXTRACTED"))
                .andExpect(jsonPath("$.data.extractionChecks").value(0))
                .andExpect(jsonPath("$.data.next").value("ANALYZE"));
    }

    @Test
    void 항목을_모두_확인하면_EXTRACTED가_되고_force_없이_분석을_시작한다() throws Exception {
        long versionId = data(create(tablePdf())).get("versionId").asLong();

        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"CONFIRM\"}]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value(versionId))
                .andExpect(jsonPath("$.data.status").value("EXTRACTED"))
                .andExpect(jsonPath("$.data.remainingChecks").value(0));
        assertThat(content(versionId).path("attrs").path("extractionChecks").get(0).path("status").asString())
                .isEqualTo("CONFIRMED");

        mockMvc.perform(post("/api/v1/versions/" + versionId + "/analyze").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isAccepted());
        waitForAnalysis(versionId);
    }

    @Test
    void 다시_고치기를_누르면_확인_전으로_돌아간다() throws Exception {
        long versionId = data(create(tablePdf())).get("versionId").asLong();
        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"EDIT\"}]}")
                .andExpect(jsonPath("$.data.status").value("EXTRACTED"));

        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"REOPEN\"}]}")
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.remainingChecks").value(1));
    }

    @Test
    void 원문을_고쳐도_확인_항목_목록은_남고_문단_표시는_보낸_대로_저장한다() throws Exception {
        long versionId = data(create(tablePdf())).get("versionId").asLong();

        // 편집기가 doc.attrs를 빼고 보내도 목록은 서버가 지킴
        edit(versionId, """
                {"content": {"type": "doc", "content": [
                  {"type": "paragraph", "attrs": {"extractionCheck": 1},
                   "content": [{"type": "text", "text": "Plan: Basic 9900, Pro 19900"}]}]}}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.remainingChecks").value(1));

        JsonNode content = content(versionId);
        assertThat(paragraphs(content, 1)).containsExactly("Plan: Basic 9900, Pro 19900");
        assertThat(content.path("attrs").path("extractionChecks")).hasSize(1);
    }

    @Test
    void 잘못된_요청은_400() throws Exception {
        long versionId = data(create(tablePdf())).get("versionId").asLong();

        edit(versionId, "{}").andExpect(status().isBadRequest());
        edit(versionId, "{\"checks\": [{\"index\": 9, \"action\": \"CONFIRM\"}]}").andExpect(status().isBadRequest());
        edit(versionId, "{\"checks\": [{\"index\": 1, \"action\": \"DELETE\"}]}").andExpect(status().isBadRequest());
        edit(versionId, "{\"content\": {\"type\": \"paragraph\"}}").andExpect(status().isBadRequest());
    }

    @Test
    void 분석을_시작했거나_마친_원문은_고칠_수_없다() throws Exception {
        long versionId = data(create(tablePdf())).get("versionId").asLong();
        String body = "{\"checks\": [{\"index\": 1, \"action\": \"CONFIRM\"}]}";

        setStatus(versionId, "ANALYZING");
        edit(versionId, body).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("AI_409_ALREADY_RUNNING"));
        setStatus(versionId, "READY");
        edit(versionId, body).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DOC_409_ALREADY_ANALYZED"));
        // 분석이 실패한 원문은 고쳐서 다시 시작할 수 있음
        setStatus(versionId, "FAILED");
        edit(versionId, body).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("EXTRACTED"));
    }

    @Test
    void 최신_버전만_관리자_기획자만_고친다() throws Exception {
        JsonNode created = data(create(tablePdf()));
        long versionId = created.get("versionId").asLong();
        String body = "{\"checks\": [{\"index\": 1, \"action\": \"CONFIRM\"}]}";

        User developer = member("dev", "BACKEND");
        mockMvc.perform(patch("/api/v1/versions/" + versionId).header(HttpHeaders.AUTHORIZATION, bearer(developer))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        jdbcTemplate.update("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, 1, 1, 'PASTE', '{"type": "doc", "content": []}', 'EXTRACTED', ?, now())
                """, created.get("projectId").asLong(), owner.getId());
        edit(versionId, body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_LATEST_VERSION"));
    }

    @Test
    void 파일을_다시_올리면_같은_버전에서_다시_추출한다() throws Exception {
        long versionId = data(create(tablePdf())).get("versionId").asLong();

        // 붙여넣은 글로 바꾸면 확인할 곳이 없어 바로 분석으로
        replaceFile(versionId, null, "1. 개요\n반찬 픽업 예약 앱이다.")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value(versionId))
                .andExpect(jsonPath("$.data.version").value("v1"))
                .andExpect(jsonPath("$.data.status").value("EXTRACTED"))
                .andExpect(jsonPath("$.data.extractionChecks").value(0))
                .andExpect(jsonPath("$.data.next").value("ANALYZE"));
        assertThat(jdbcTemplate.queryForMap("SELECT source, file_key, file_name FROM document_versions WHERE document_version_id = ?",
                versionId)).containsEntry("source", "PASTE").containsEntry("file_key", null).containsEntry("file_name", null);

        // 다시 표가 있는 PDF로
        replaceFile(versionId, tablePdf(), null)
                .andExpect(jsonPath("$.data.status").value("CHECKING"))
                .andExpect(jsonPath("$.data.extractionChecks").value(1))
                .andExpect(jsonPath("$.data.next").value("EXTRACTION_CHECK"));
        String key = fileKey(versionId);
        assertThat(STORAGE.resolve(key)).exists();

        // PDF를 또 바꾸면 새 위치에 저장하고 앞선 파일은 덮어쓰지 않음
        replaceFile(versionId, tablePdf(), null).andExpect(status().isOk());
        String replaced = fileKey(versionId);
        assertThat(replaced).isNotEqualTo(key);
        assertThat(STORAGE.resolve(replaced)).exists();
        assertThat(STORAGE.resolve(key)).exists();
    }

    @Test
    void 분석을_시작한_버전은_파일을_바꿀_수_없다() throws Exception {
        long versionId = data(create(tablePdf())).get("versionId").asLong();

        for (String status : List.of("ANALYZING", "READY", "FAILED")) {
            setStatus(versionId, status);
            replaceFile(versionId, null, "새 글")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DOC_409_ALREADY_ANALYZED"));
        }
    }

    @Test
    void 다시_올린_파일도_PDF_검사를_한다() throws Exception {
        long versionId = data(create(tablePdf())).get("versionId").asLong();

        replaceFile(versionId, new MockMultipartFile("file", "plan.pdf", "application/pdf", "not a pdf".getBytes()), null)
                .andExpect(status().isUnsupportedMediaType());
        replaceFile(versionId, null, null).andExpect(status().isBadRequest());
    }

    // 3칸짜리 줄 2개 (표) + 본문
    private MockMultipartFile tablePdf() throws Exception {
        return pdf(List.of(
                new Text(50, 720, "Monthly plans for the side dish app."),
                new Text(50, 690, "Plan"), new Text(220, 690, "Basic"), new Text(390, 690, "Pro"),
                new Text(50, 670, "Price"), new Text(220, 670, "9900"), new Text(390, 670, "19900"),
                new Text(50, 640, "Prices exclude VAT.")));
    }

    // 같은 높이에 왼쪽 단 · 오른쪽 단이 5줄
    private MockMultipartFile twoColumnPdf() throws Exception {
        List<Text> texts = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            texts.add(new Text(50, 720 - i * 20, "Left column line " + i + " text"));
            texts.add(new Text(330, 720 - i * 20, "Right column line " + i + " text"));
        }
        return pdf(texts);
    }

    private MockMultipartFile simplePdf() throws Exception {
        return pdf(List.of(new Text(50, 700, "Order cancel is allowed until 2 hours before pickup.")));
    }

    private record Text(float x, float y, String text) {
    }

    private MockMultipartFile pdf(List<Text> texts) throws Exception {
        return pdf(texts, PDRectangle.LETTER, PDRectangle.LETTER);
    }

    private MockMultipartFile pdf(List<Text> texts, PDRectangle mediaBox, PDRectangle cropBox) throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(mediaBox);
            page.setCropBox(cropBox);
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                for (Text text : texts) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    stream.newLineAtOffset(text.x(), text.y());
                    stream.showText(text.text());
                    stream.endText();
                }
            }
            document.save(out);
            return new MockMultipartFile("file", "plan.pdf", "application/pdf", out.toByteArray());
        }
    }

    private ResultActions create(MockMultipartFile file) throws Exception {
        return mockMvc.perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .file(file)
                .param("name", "반찬앱")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private static final String BLOOM = """
            BLOOM 기획서 v1.3
            항목
            내용
            버전
            1.3
            작성일
            1.0 2026-10-22 / 1.1 2026-10-29 / 1.3 2026-11-12
            상태
            1.3 정리본. 개발 착수 전 검토용
            기준 플랫폼
            모바일(iOS·Android) 앱 우선
            웹 대응
            2차 오픈 때 반응형 웹 제공

            1. 개요
            BLOOM은 꽃 정기 구독 앱이다.
            사용자는 매주 받을 꽃을 고를 수 있다.
            """;

    private ResultActions createText(String text) throws Exception {
        return mockMvc.perform(multipart("/api/v1/teams/" + teamId + "/projects")
                .param("text", text)
                .param("name", "BLOOM")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private ResultActions analyze(long versionId, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/versions/" + versionId + "/analyze")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions getVersion(long versionId) throws Exception {
        return mockMvc.perform(get("/api/v1/versions/" + versionId).header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private ResultActions edit(long versionId, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/versions/" + versionId)
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions replaceFile(long versionId, MockMultipartFile file, String text) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart(HttpMethod.PUT, "/api/v1/versions/" + versionId + "/file");
        if (file != null) {
            request.file(file);
        }
        if (text != null) {
            request.param("text", text);
        }
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private String fileKey(long versionId) {
        return jdbcTemplate.queryForObject("SELECT file_key FROM document_versions WHERE document_version_id = ?",
                String.class, versionId);
    }

    private JsonNode content(long versionId) {
        return objectMapper.readTree(jdbcTemplate.queryForObject(
                "SELECT content FROM document_versions WHERE document_version_id = ?", String.class, versionId));
    }

    // 확인 항목 번호가 check인 문단 글 (null이면 표시가 없는 문단)
    private static List<String> paragraphs(JsonNode content, Integer check) {
        List<String> texts = new ArrayList<>();
        for (JsonNode block : content.path("content")) {
            JsonNode mark = block.path("attrs").path("extractionCheck");
            boolean matches = check == null ? mark.isMissingNode() : mark.asInt(-1) == check;
            if (matches) {
                texts.add(block.path("content").get(0).path("text").asString());
            }
        }
        return texts;
    }

    private void setStatus(long versionId, String status) {
        jdbcTemplate.update("UPDATE document_versions SET status = ? WHERE document_version_id = ?", status, versionId);
    }

    // 분석 작업이 끝나야 정리할 수 있음 (최대 5초)
    private void waitForAnalysis(long versionId) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            String status = jdbcTemplate.queryForObject(
                    "SELECT status FROM document_versions WHERE document_version_id = ?", String.class, versionId);
            if ("READY".equals(status) || "FAILED".equals(status)) {
                return;
            }
            Thread.sleep(100);
        }
    }

    private User member(String localPart, String job) {
        User user = user(localPart, localPart);
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, true, false, 'ACTIVE', now(), now()) RETURNING team_member_id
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
