package com.plint.domain.notification;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.hamcrest.Matchers;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 팀 알림 설정 (TEAM-17 · 18). 팀: 대표 · 관리자 · 제안자
 */
@SpringBootTest
@AutoConfigureMockMvc
class NotificationSettingApiTest {

    private static final String DOMAIN = "@notisetting.test.plint";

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
    private User admin;
    private User proposer;
    private long teamId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        teamId = objectMapper.readTree(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"), owner).andReturn().getResponse().getContentAsString())
                .get("data").get("teamId").asLong();
        admin = member("admin", "정관리", true);
        proposer = member("proposer", "오제안", false);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        jdbcTemplate.update("DELETE FROM user_notification_settings WHERE user_id IN (" + users + ")");
        for (Long id : teamIds) {
            jdbcTemplate.update("DELETE FROM team_member_jobs WHERE team_member_id IN "
                    + "(SELECT team_member_id FROM team_members WHERE team_id = ?)", id);
            jdbcTemplate.update("DELETE FROM team_members WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM teams WHERE team_id = ?", id);
        }
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + DOMAIN + "'");
    }

    @Test
    void 저장한_적_없으면_기본값이고_각자_자기_설정만_바꾼다() throws Exception {
        perform(get(url()), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(23))
                .andExpect(jsonPath("$.data.items[?(@.type == 'ISSUE_ASSIGNED')].mode").value(Matchers.contains("INSTANT")))
                .andExpect(jsonPath("$.data.items[?(@.type == 'ISSUE_ASSIGNED')].locked").value(Matchers.contains(true)))
                .andExpect(jsonPath("$.data.items[?(@.type == 'NEW_DOC_VERSION')].mode").value(Matchers.contains("DIGEST")))
                .andExpect(jsonPath("$.data.items[?(@.type == 'NEW_DOC_VERSION')].group").value(Matchers.contains("DOCUMENT")))
                .andExpect(jsonPath("$.data.digestTimes", Matchers.contains("09:00")))
                .andExpect(jsonPath("$.data.dnd.enabled").value(false));

        save(admin, """
                {"items": [{"type": "NEW_DOC_VERSION", "mode": "INSTANT"}, {"type": "NEW_APPLICANT", "mode": "OFF"}],
                 "digestTimes": ["18:00", "09:00"], "dnd": {"enabled": true, "start": "22:00", "end": "08:00"}}
                """).andExpect(status().isOk());

        // 다른 사람(같은 팀 대표 포함)의 설정은 그대로 기본값
        perform(get(url()), owner)
                .andExpect(jsonPath("$.data.items[?(@.type == 'NEW_DOC_VERSION')].mode").value(Matchers.contains("DIGEST")))
                .andExpect(jsonPath("$.data.dnd.enabled").value(false));
        perform(get(url()), admin)
                .andExpect(jsonPath("$.data.items[?(@.type == 'NEW_DOC_VERSION')].mode").value(Matchers.contains("INSTANT")))
                .andExpect(jsonPath("$.data.items[?(@.type == 'NEW_APPLICANT')].mode").value(Matchers.contains("OFF")))
                .andExpect(jsonPath("$.data.items[?(@.type == 'NEW_ISSUE')].mode").value(Matchers.contains("DIGEST")))
                .andExpect(jsonPath("$.data.digestTimes", Matchers.contains("09:00", "18:00")))
                .andExpect(jsonPath("$.data.dnd.start").value("22:00"))
                .andExpect(jsonPath("$.data.dnd.end").value("08:00"));

        // dnd를 안 보내면 그대로, 끄면 지워짐
        save(admin, "{\"digestTimes\": [\"09:00\"]}").andExpect(status().isOk());
        perform(get(url()), admin).andExpect(jsonPath("$.data.dnd.enabled").value(true));
        save(admin, "{\"digestTimes\": [\"09:00\"], \"dnd\": {\"enabled\": false}}").andExpect(status().isOk());
        perform(get(url()), admin).andExpect(jsonPath("$.data.dnd.enabled").value(false))
                .andExpect(jsonPath("$.data.dnd.start").doesNotExist());

        // 종류만 보내도 저장되고 요약 시간 · 방해 금지는 그대로
        save(admin, "{\"items\": [{\"type\": \"NEW_ISSUE\", \"mode\": \"INSTANT\"}]}").andExpect(status().isOk());
        perform(get(url()), admin)
                .andExpect(jsonPath("$.data.digestTimes", Matchers.contains("09:00")))
                .andExpect(jsonPath("$.data.items[?(@.type == 'NEW_ISSUE')].mode", Matchers.contains("INSTANT")));
    }

    @Test
    void 관리자가_아니어도_자기_설정을_보고_바꾸며_입력을_검사한다() throws Exception {
        perform(get(url()), proposer).andExpect(status().isOk());
        save(proposer, "{\"digestTimes\": [\"09:00\"]}").andExpect(status().isOk());

        save(admin, "{\"items\": [{\"type\": \"ISSUE_ASSIGNED\", \"mode\": \"OFF\"}], \"digestTimes\": [\"09:00\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_400_LOCKED_TYPE"));
        save(admin, "{\"items\": [{\"type\": \"APPLICATION_STAGE\", \"mode\": \"OFF\"}], \"digestTimes\": [\"09:00\"]}")
                .andExpect(status().isBadRequest());
        save(admin, "{\"items\": [{\"type\": \"NEW_ISSUE\", \"mode\": \"LATER\"}], \"digestTimes\": [\"09:00\"]}")
                .andExpect(status().isBadRequest());
        save(admin, "{\"digestTimes\": []}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("요약 메일 받을 시간을 최소 1개 이상 설정해 주세요."));
        save(admin, "{\"digestTimes\": [\"09:00\", \"12:00\", \"15:00\", \"18:00\"]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("요약 메일 시간은 최대 3개까지 설정할 수 있습니다."));
        save(admin, "{\"digestTimes\": [\"09:00\", \"09:00\"]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("이미 설정된 시간입니다."));
        save(admin, "{\"digestTimes\": [\"9시\"]}").andExpect(status().isBadRequest());
        save(admin, "{\"digestTimes\": [\"09:00\"], \"dnd\": {\"enabled\": true, \"start\": \"22:00\"}}")
                .andExpect(status().isBadRequest());
        // enabled 없이 보내면 지우지 않고 400
        save(admin, "{\"dnd\": {\"start\": \"22:00\", \"end\": \"08:00\"}}").andExpect(status().isBadRequest());
        save(admin, "{\"items\": [{\"type\": \"NEW_ISSUE\", \"mode\": \"OFF\"}, {\"type\": \"NEW_ISSUE\", \"mode\": \"INSTANT\"}]}")
                .andExpect(status().isBadRequest());
        save(admin, "{\"items\": [{\"type\": \"ISSUE_ASSIGNED\", \"mode\": \"DIGEST\"}]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("담당 이슈 알림은 늘 즉시 받으며 바꿀 수 없습니다."));
    }

    private String url() {
        return "/api/v1/me/notification-settings";
    }

    private ResultActions save(User user, String body) throws Exception {
        return perform(put(url()).contentType(MediaType.APPLICATION_JSON).content(body), user);
    }

    private User member(String localPart, String name, boolean admin) {
        User user = user(localPart, name);
        jdbcTemplate.update("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, ?, false, 'ACTIVE', now(), now())
                """, teamId, user.getId(), admin);
        return user;
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, User user) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(user.getId())));
    }

    private User user(String localPart, String name) {
        User user = User.createWithEmail(localPart + DOMAIN, "hash", name);
        user.verifyEmail(LocalDateTime.now());
        return userRepository.save(user);
    }
}
