package com.plint.domain.figma;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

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

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.infra.figma.FigmaClient;
import com.plint.infra.figma.FigmaClient.Preview;

/**
 * Figma 링크 (FIG-01 ~ 06). 팀: 대표(관리자) · 기획자 · 개발자, 프로젝트 쇼핑몰 리뉴얼. 피그마 oEmbed는 가짜로
 */
@SpringBootTest
@AutoConfigureMockMvc
class FigmaLinkApiTest {

    private static final String DOMAIN = "@figma.test.plint";
    private static final String SIGNUP = "https://www.figma.com/design/k2Fx8Qm7aB3cD4eF5gH6iJ/회원가입?node-id=12-340";
    private static final String CART = "https://www.figma.com/proto/Zz9Yy8Xx7Ww6Vv5Uu4Tt3S/장바구니?node-id=1-2";
    private static final String BOARD = "https://www.figma.com/board/Aa1Bb2Cc3Dd4Ee5Ff6Gg7H/정보-구조";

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
    private FigmaClient figmaClient;

    private User owner;
    private User planner;
    private User developer;
    private User outsider;
    private long projectId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        when(figmaClient.preview(anyString())).thenReturn(Optional.empty());
        owner = user("owner", "한서윤");
        long teamId = data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"), owner)).get("teamId").asLong();
        planner = member(teamId, "plan", "김기획", "PLANNER");
        developer = member(teamId, "dev", "정개발", "FRONTEND");
        outsider = user("outsider", "남팀원");
        projectId = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, '쇼핑몰 리뉴얼', now()) RETURNING project_id",
                Long.class, teamId);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM figma_links WHERE project_id IN (SELECT project_id FROM projects WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM projects WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
        reset(figmaClient);
    }

    @Test
    void 링크를_확인하면_종류와_파일_이름_미리보기를_돌려주고_저장하지_않는다() throws Exception {
        when(figmaClient.preview(SIGNUP)).thenReturn(Optional.of(preview("회원가입 플로우 v3")));

        preview(planner, SIGNUP)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.kind").value("DESIGN"))
                .andExpect(jsonPath("$.data.fileName").value("회원가입 플로우 v3"))
                .andExpect(jsonPath("$.data.thumbnailUrl").value("https://cdn.figma.test/회원가입 플로우 v3.png"))
                .andExpect(jsonPath("$.data.previewable").value(true));
        // 썸네일이 아직 없는 새 파일도 피그마가 답하면 볼 수 있음
        when(figmaClient.preview(CART)).thenReturn(Optional.of(new Preview("새 파일", null, null)));
        preview(planner, CART)
                .andExpect(jsonPath("$.data.fileName").value("새 파일"))
                .andExpect(jsonPath("$.data.thumbnailUrl").doesNotExist())
                .andExpect(jsonPath("$.data.previewable").value(true));
        preview(planner, BOARD)   // 공유가 막힌 파일
                .andExpect(jsonPath("$.data.kind").value("FIGJAM"))
                .andExpect(jsonPath("$.data.fileName").doesNotExist())
                .andExpect(jsonPath("$.data.previewable").value(false));

        assertThat(count()).isZero();
    }

    @Test
    void 피그마_파일_링크가_아니면_400() throws Exception {
        for (String url : List.of("", "https://example.com/design/k2Fx8Qm7aB3cD4eF5gH6iJ/x",
                "http://www.figma.com/design/k2Fx8Qm7aB3cD4eF5gH6iJ/x", "https://www.figma.com/files/recent",
                "https://www.figma.com/design/짧은키/x", "피그마 링크")) {
            preview(planner, url)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("FIGMA_400_INVALID_URL"));
        }
        create(planner, "https://evil.figma.com.example.com/design/k2Fx8Qm7aB3cD4eF5gH6iJ/x", "가짜")
                .andExpect(status().isBadRequest());
        verify(figmaClient, never()).preview(anyString());
    }

    @Test
    void 추가하면_목록과_보기에_보이고_이름을_비우면_파일_이름() throws Exception {
        when(figmaClient.preview(SIGNUP)).thenReturn(Optional.of(preview("회원가입 플로우 v3")));
        long id = linkId(create(planner, "  " + SIGNUP + "  ", " ").andExpect(status().isCreated()));

        detail(developer, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("회원가입 플로우 v3"))
                .andExpect(jsonPath("$.data.url").value(SIGNUP))
                .andExpect(jsonPath("$.data.embedUrl").value(
                        "https://embed.figma.com/design/k2Fx8Qm7aB3cD4eF5gH6iJ/회원가입?node-id=12-340&embed-host=plint"))
                .andExpect(jsonPath("$.data.kind").value("DESIGN"))
                .andExpect(jsonPath("$.data.fileName").value("회원가입 플로우 v3"))
                .andExpect(jsonPath("$.data.previewable").value(true))
                .andExpect(jsonPath("$.data.createdByName").value("김기획"))
                .andExpect(jsonPath("$.data.editable").value(false));
        detail(planner, id).andExpect(jsonPath("$.data.editable").value(true));
        detail(owner, id).andExpect(jsonPath("$.data.editable").value(true));   // 관리자

        create(developer, CART, "장바구니 프로토타입").andExpect(status().isCreated());
        create(developer, SIGNUP, "또 회원가입")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FIGMA_409_DUPLICATED"));
    }

    @Test
    void 추가하면_피그마_파일의_마지막_편집_시각을_함께_준다() throws Exception {
        when(figmaClient.preview(SIGNUP)).thenReturn(Optional.of(preview("회원가입 플로우 v3")));
        when(figmaClient.editedAt(SIGNUP)).thenReturn(Optional.of(java.time.Instant.parse("2026-12-06T08:48:37Z")));
        long id = linkId(create(planner, SIGNUP, null).andExpect(status().isCreated()));

        detail(planner, id).andExpect(jsonPath("$.data.figmaEditedAt").value("2026-12-06T17:48:37+09:00"));
        // 공유가 막힌 파일은 편집 시각도 없음
        long board = linkId(create(planner, BOARD, "정보 구조 회의").andExpect(status().isCreated()));
        detail(planner, board).andExpect(jsonPath("$.data.figmaEditedAt").doesNotExist());
    }

    @Test
    void 미리보기를_못_받아도_이름이_있으면_추가되고_이름도_없으면_400() throws Exception {
        create(planner, BOARD, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
        long id = linkId(create(planner, BOARD, "정보 구조 회의").andExpect(status().isCreated()));

        detail(planner, id)
                .andExpect(jsonPath("$.data.name").value("정보 구조 회의"))
                .andExpect(jsonPath("$.data.kind").value("FIGJAM"))
                .andExpect(jsonPath("$.data.thumbnailUrl").doesNotExist())
                .andExpect(jsonPath("$.data.previewable").value(false));
    }

    @Test
    void 목록은_최근순이고_종류_필터와_검색_개수를_준다() throws Exception {
        when(figmaClient.preview(SIGNUP)).thenReturn(Optional.of(preview("회원가입 플로우 v3")));
        when(figmaClient.preview(CART)).thenReturn(Optional.of(preview("장바구니 프로토타입")));
        long signup = linkId(create(planner, SIGNUP, null));
        long cart = linkId(create(planner, CART, null));
        long board = linkId(create(developer, BOARD, "정보 구조 회의"));

        list(developer, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts.all").value(3))
                .andExpect(jsonPath("$.data.counts.design").value(1))
                .andExpect(jsonPath("$.data.counts.prototype").value(1))
                .andExpect(jsonPath("$.data.counts.figjam").value(1))
                .andExpect(jsonPath("$.data.links.length()").value(3))
                .andExpect(jsonPath("$.data.links[0].figmaLinkId").value(board))
                .andExpect(jsonPath("$.data.links[2].figmaLinkId").value(signup));
        list(developer, "?kind=prototype")
                .andExpect(jsonPath("$.data.counts.all").value(3))
                .andExpect(jsonPath("$.data.links.length()").value(1))
                .andExpect(jsonPath("$.data.links[0].figmaLinkId").value(cart));
        list(developer, "?keyword=회원")
                .andExpect(jsonPath("$.data.counts.all").value(1))
                .andExpect(jsonPath("$.data.counts.prototype").value(0))
                .andExpect(jsonPath("$.data.links[0].figmaLinkId").value(signup));
        list(developer, "?kind=PAGE").andExpect(status().isBadRequest());
    }

    @Test
    void 미리보기_주소가_만료되면_목록에서_다시_받는다() throws Exception {
        when(figmaClient.preview(SIGNUP)).thenReturn(Optional.of(preview("회원가입 플로우 v3")));
        long id = linkId(create(planner, SIGNUP, "회원가입"));
        jdbcTemplate.update("UPDATE figma_links SET thumbnail_expires_at = now() - interval '1 minute' WHERE figma_link_id = ?", id);
        when(figmaClient.preview(SIGNUP)).thenReturn(Optional.of(preview("회원가입 플로우 v4")));

        list(planner, "")
                .andExpect(jsonPath("$.data.links[0].name").value("회원가입"))
                .andExpect(jsonPath("$.data.links[0].fileName").value("회원가입 플로우 v4"))
                .andExpect(jsonPath("$.data.links[0].thumbnailUrl").value("https://cdn.figma.test/회원가입 플로우 v4.png"));
        assertThat(jdbcTemplate.queryForObject("SELECT file_name FROM figma_links WHERE figma_link_id = ?", String.class, id))
                .isEqualTo("회원가입 플로우 v4");

        // 공유를 막으면 미리보기 없음으로, 파일 이름은 그대로
        jdbcTemplate.update("UPDATE figma_links SET thumbnail_expires_at = now() WHERE figma_link_id = ?", id);
        when(figmaClient.preview(SIGNUP)).thenReturn(Optional.empty());
        detail(planner, id)
                .andExpect(jsonPath("$.data.fileName").value("회원가입 플로우 v4"))
                .andExpect(jsonPath("$.data.previewable").value(false));
        // 못 받은 링크는 바로 다시 부르지 않음
        reset(figmaClient);
        detail(planner, id).andExpect(status().isOk());
        verify(figmaClient, never()).preview(eq(SIGNUP));
    }

    @Test
    void 같은_프로젝트에_같은_이름은_추가도_변경도_409() throws Exception {
        when(figmaClient.preview(SIGNUP)).thenReturn(Optional.of(preview("회원가입 플로우 v3")));
        long board = linkId(create(planner, BOARD, "정보 구조 회의").andExpect(status().isCreated()));

        // 직접 쓴 이름 · 파일 이름으로 채운 이름 모두, 대소문자 · 앞뒤 공백 무시
        create(planner, CART, " 정보 구조 회의 ")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FIGMA_409_DUPLICATED_NAME"));
        create(planner, SIGNUP, null).andExpect(status().isCreated());
        rename(planner, board, "회원가입 플로우 V3")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FIGMA_409_DUPLICATED_NAME"));
        // 자기 이름 그대로 저장은 됨
        rename(planner, board, "정보 구조 회의").andExpect(status().isOk());
    }

    @Test
    void 이름_바꾸기와_삭제는_추가한_사람과_관리자만() throws Exception {
        long id = linkId(create(planner, BOARD, "정보 구조 회의"));

        rename(developer, id, "남의 링크").andExpect(status().isForbidden());
        perform(delete("/api/v1/figma-links/" + id), developer).andExpect(status().isForbidden());
        rename(planner, id, " ").andExpect(status().isBadRequest());
        rename(planner, id, "IA 회의").andExpect(status().isOk());
        detail(developer, id).andExpect(jsonPath("$.data.name").value("IA 회의"));

        perform(delete("/api/v1/figma-links/" + id), owner).andExpect(status().isOk());
        detail(planner, id)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FIGMA_404_LINK_NOT_FOUND"));
    }

    @Test
    void 팀_밖_사람은_볼_수도_추가할_수도_없다() throws Exception {
        long id = linkId(create(planner, BOARD, "정보 구조 회의"));

        list(outsider, "").andExpect(status().isForbidden());
        detail(outsider, id).andExpect(status().isForbidden());
        create(outsider, CART, "장바구니").andExpect(status().isForbidden());
        preview(outsider, CART).andExpect(status().isForbidden());
        perform(delete("/api/v1/figma-links/" + id), outsider).andExpect(status().isForbidden());
        assertThat(count()).isEqualTo(1);
    }

    private static Preview preview(String fileName) {
        return new Preview(fileName, "https://cdn.figma.test/" + fileName + ".png",
                Instant.now().plus(16, ChronoUnit.HOURS));
    }

    private ResultActions preview(User user, String url) throws Exception {
        return perform(post("/api/v1/projects/" + projectId + "/figma-links/preview")
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(new Body(url, null))), user);
    }

    private ResultActions create(User user, String url, String name) throws Exception {
        return perform(post("/api/v1/projects/" + projectId + "/figma-links")
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(new Body(url, name))), user);
    }

    private ResultActions rename(User user, long id, String name) throws Exception {
        return perform(patch("/api/v1/figma-links/" + id)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(new Body(null, name))), user);
    }

    private ResultActions detail(User user, long id) throws Exception {
        return perform(get("/api/v1/figma-links/" + id), user);
    }

    private ResultActions list(User user, String query) throws Exception {
        return perform(get("/api/v1/projects/" + projectId + "/figma-links" + query), user);
    }

    private record Body(String url, String name) {
    }

    private long linkId(ResultActions result) throws Exception {
        return data(result).get("figmaLinkId").asLong();
    }

    private int count() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM figma_links WHERE project_id = ?", Integer.class, projectId);
    }

    private User member(long teamId, String localPart, String name, String job) {
        User user = user(localPart, name);
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, false, false, 'ACTIVE', now(), now()) RETURNING team_member_id
                """, Long.class, teamId, user.getId());
        jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, ?)", memberId, job);
        return user;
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
