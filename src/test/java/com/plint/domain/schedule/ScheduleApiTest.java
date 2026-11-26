package com.plint.domain.schedule;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;

/**
 * 일정 캘린더 (CAL-01 ~ 04). 팀: 대표(직무 없음) · 개발자 · 기획자, 프로젝트 반찬앱. 기준 달은 2026-11
 */
@SpringBootTest
@AutoConfigureMockMvc
class ScheduleApiTest {

    private static final String DOMAIN = "@schedule.test.plint";
    private static final LocalDate DAY = LocalDate.of(2026, 11, 10);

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
    private User developer;
    private User planner;
    private long projectId;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        owner = user("owner", "한서윤");
        long teamId = data(perform(post("/api/v1/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"그로서리랩\"}"), owner)).get("teamId").asLong();
        developer = member(teamId, "dev", "정개발", "BACKEND");
        planner = member(teamId, "plan", "김기획", "PLANNER");
        projectId = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, '반찬앱', now()) RETURNING project_id",
                Long.class, teamId);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            jdbcTemplate.update("DELETE FROM events WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM job_posts WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM decisions WHERE issue_id IN (SELECT issue_id FROM issues WHERE project_id IN ("
                    + projects + "))");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN "
                    + "(SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + "))");
            jdbcTemplate.update("DELETE FROM requirements WHERE project_id IN (" + projects + ")");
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
    void 일정을_추가하면_캘린더에_보이고_개인_일정은_만든_사람에게만_보인다() throws Exception {
        long team = eventId(create(planner, event("주간 회의", "TEAM", "10:00", "11:00")).andExpect(status().isCreated()));
        long personal = eventId(create(planner, event("치과", "PERSONAL", null, null)));
        create(developer, event("다른 달", "TEAM", null, null).replace(DAY.toString(), "2026-12-20"));

        calendar(planner, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.events.length()").value(2))
                .andExpect(jsonPath("$.data.events[0].eventId").value(personal))   // 종일 일정이 먼저
                .andExpect(jsonPath("$.data.events[0].startTime").doesNotExist())
                .andExpect(jsonPath("$.data.events[1].eventId").value(team))
                .andExpect(jsonPath("$.data.events[1].startTime").value("10:00"))
                .andExpect(jsonPath("$.data.events[1].endTime").value("11:00"))
                .andExpect(jsonPath("$.data.events[1].mine").value(true))
                .andExpect(jsonPath("$.data.events[1].interview").value(false));
        calendar(developer, "")
                .andExpect(jsonPath("$.data.events.length()").value(1))
                .andExpect(jsonPath("$.data.events[0].title").value("주간 회의"))
                .andExpect(jsonPath("$.data.events[0].mine").value(false));
    }

    @Test
    void 버전과_내_결정기한을_같이_보이고_태스크는_개발_직무에게만() throws Exception {
        long version = jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, 2, 0, 'PASTE', '{"type": "doc", "content": []}', 'READY', ?, '2026-11-05 10:00+09')
                RETURNING document_version_id
                """, Long.class, projectId, owner.getId());
        long decided = issue(4, null, "APPROVED", developer);
        jdbcTemplate.update("""
                INSERT INTO decisions (issue_id, result, reason, decided_by, decided_at)
                VALUES (?, 'APPROVED', '이유', ?, '2026-11-12 09:00+09')
                """, decided, owner.getId());   // 결정된 날은 캘린더에 안 보임
        long deadline = issue(5, LocalDate.of(2026, 11, 20), "DISCUSSION", developer);
        issue(6, LocalDate.of(2026, 11, 21), "REJECTED", developer);   // 결정된 이슈의 기한은 안 보임
        long othersDeadline = issue(7, LocalDate.of(2026, 11, 22), "DISCUSSION", planner);   // 남이 담당인 기한
        jdbcTemplate.update("""
                INSERT INTO tasks (project_id, task_no, title, status, assignee_id, start_date, end_date, created_via, created_at, updated_at)
                VALUES (?, 8, '가입 폼 UI', 'TODO', ?, '2026-11-09', '2026-11-13', 'MANUAL', now(), now()),
                       (?, 9, '남의 태스크', 'IN_PROGRESS', ?, '2026-11-09', '2026-11-13', 'MANUAL', now(), now()),
                       (?, 10, '취소됨', 'CANCELED', ?, '2026-11-09', '2026-11-13', 'MANUAL', now(), now())
                """, projectId, developer.getId(), projectId, planner.getId(), projectId, developer.getId());
        // 남의 태스크는 결정 대기 이슈(I-05)에 걸린 요구사항에 연결 → 잠김
        long requirement = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority_confirmed, created_via, created_at)
                VALUES (?, 1, '{POLICY}', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId);
        jdbcTemplate.update("INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (?, ?)", deadline, requirement);
        jdbcTemplate.update("UPDATE tasks SET requirement_id = ? WHERE project_id = ? AND task_no = 9", requirement, projectId);

        calendar(developer, "")
                .andExpect(jsonPath("$.data.versions[0].version").value("v2"))
                .andExpect(jsonPath("$.data.versions[0].versionId").value(version))
                .andExpect(jsonPath("$.data.versions[0].date").value("2026-11-05"))
                .andExpect(jsonPath("$.data.decisions.length()").value(1))
                .andExpect(jsonPath("$.data.decisions[0].issueId").value(deadline))
                .andExpect(jsonPath("$.data.decisions[0].label").value("I-05"))
                .andExpect(jsonPath("$.data.decisions[0].kind").value("DEADLINE"))
                .andExpect(jsonPath("$.data.tasks.length()").value(2))
                .andExpect(jsonPath("$.data.tasks[0].label").value("T-08"))
                .andExpect(jsonPath("$.data.tasks[0].mine").value(true))
                .andExpect(jsonPath("$.data.tasks[0].blocked").value(false))
                .andExpect(jsonPath("$.data.tasks[1].blocked").value(true));
        calendar(developer, "&myTasksOnly=true").andExpect(jsonPath("$.data.tasks.length()").value(1));
        calendar(planner, "")
                .andExpect(jsonPath("$.data.tasks").isEmpty())
                .andExpect(jsonPath("$.data.decisions.length()").value(1))
                .andExpect(jsonPath("$.data.decisions[0].issueId").value(othersDeadline));
    }

    @Test
    void 분석이_끝난_버전만_보이고_앞_READY_버전보다_수정_추가_삭제된_요구사항을_센다() throws Exception {
        long v1 = version(1, 0, "READY", "2026-11-03 10:00+09");
        version(1, 1, "FAILED", "2026-11-04 10:00+09");
        long v2 = version(2, 0, "READY", "2026-11-05 10:00+09");
        version(3, 0, "ANALYZING", "2026-11-06 10:00+09");
        long kept = requirement(1);
        long edited = requirement(2);
        long removed = requirement(3);
        long added = requirement(4);
        revision(kept, v1, "그대로");
        revision(edited, v1, "옛 문장");
        revision(removed, v1, "지운 문장");
        revision(kept, v2, "그대로");
        revision(edited, v2, "새 문장");
        revision(added, v2, "추가한 문장");

        calendar(developer, "")
                .andExpect(jsonPath("$.data.versions.length()").value(2))
                .andExpect(jsonPath("$.data.versions[0].version").value("v1"))
                .andExpect(jsonPath("$.data.versions[0].changeCount").value(0))
                .andExpect(jsonPath("$.data.versions[1].version").value("v2"))
                .andExpect(jsonPath("$.data.versions[1].changeCount").value(3));
    }

    private long version(int major, int minor, String status, String createdAt) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, ?, ?, 'PASTE', '{"type": "doc", "content": []}', ?, ?, ?::timestamptz)
                RETURNING document_version_id
                """, Long.class, projectId, major, minor, status, owner.getId(), createdAt);
    }

    private long requirement(int reqNo) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, created_via, created_at) VALUES (?, ?, 'AI', now())
                RETURNING requirement_id
                """, Long.class, projectId, reqNo);
    }

    private void revision(long requirementId, long versionId, String text) {
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, text, created_at)
                VALUES (?, ?, ?, now())
                """, requirementId, versionId, text);
    }

    @Test
    void 만든_사람만_고치고_지우며_면접_일정은_건드릴_수_없다() throws Exception {
        long eventId = eventId(create(planner, event("주간 회의", "TEAM", "10:00", "11:00")));
        update(developer, eventId, "{\"title\": \"내가 바꿈\"}").andExpect(status().isForbidden());
        update(planner, eventId, "{\"startTime\": \"14:00\", \"endTime\": \"15:00\", \"memo\": \"장소 변경\"}")
                .andExpect(status().isOk());
        update(planner, eventId, "{\"clearTime\": true, \"endDate\": \"2026-11-11\"}").andExpect(status().isOk());
        calendar(planner, "")
                .andExpect(jsonPath("$.data.events[0].startTime").doesNotExist())
                .andExpect(jsonPath("$.data.events[0].endDate").value("2026-11-11"))
                .andExpect(jsonPath("$.data.events[0].memo").value("장소 변경"));

        long personal = eventId(create(planner, event("치과", "PERSONAL", null, null)));
        perform(delete("/api/v1/events/" + personal), developer).andExpect(status().isNotFound());
        // 팀 밖 사람에게도 남의 개인 일정은 404 (403이면 있다는 걸 알게 됨)
        perform(delete("/api/v1/events/" + personal), user("stranger", "외부인2")).andExpect(status().isNotFound());
        perform(delete("/api/v1/events/" + personal), planner).andExpect(status().isOk());

        // 면접 자동 일정: 면접 시간과 연결된 일정
        long slotId = interviewSlot();
        long interview = jdbcTemplate.queryForObject("""
                INSERT INTO events (project_id, owner_id, title, visibility, start_date, end_date, interview_slot_id, created_at)
                VALUES (?, ?, '면접 · 윤채원 (QA)', 'TEAM', ?, ?, ?, now()) RETURNING event_id
                """, Long.class, projectId, owner.getId(), DAY, DAY, slotId);
        calendar(owner, "").andExpect(jsonPath("$.data.events[1].interview").value(true));
        perform(delete("/api/v1/events/" + interview), owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SCHEDULE_409_INTERVIEW_EVENT"));
        update(owner, interview, "{\"title\": \"바꿈\"}").andExpect(status().isConflict());
    }

    @Test
    void 장소와_추가한_사람이_보이고_장소는_고치거나_지울_수_있다() throws Exception {
        long eventId = eventId(create(planner, """
                {"title": "팀 회의", "visibility": "TEAM", "startDate": "%s", "endDate": "%s", "location": " 3층 회의실 "}
                """.formatted(DAY, DAY)));
        // 다른 팀원에게도 장소 · 추가한 사람이 보임
        calendar(developer, "")
                .andExpect(jsonPath("$.data.events[0].location").value("3층 회의실"))
                .andExpect(jsonPath("$.data.events[0].ownerName").value("김기획"))
                .andExpect(jsonPath("$.data.events[0].mine").value(false));

        update(planner, eventId, "{\"location\": \"\"}").andExpect(status().isOk());
        calendar(planner, "").andExpect(jsonPath("$.data.events[0].location").doesNotExist());
        update(planner, eventId, "{\"location\": \"%s\"}".formatted("가".repeat(101)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 입력_검사() throws Exception {
        create(planner, event("회의", "TEAM", "10:00", null)).andExpect(status().isBadRequest());
        create(planner, event("회의", "TEAM", "10:03", "11:00")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("시간은 5분 단위로 입력해 주세요."));
        create(planner, event("회의", "TEAM", "11:00", "10:00")).andExpect(status().isBadRequest());
        create(planner, event("회의", "ALL", null, null)).andExpect(status().isBadRequest());
        create(planner, event(" ", "TEAM", null, null)).andExpect(status().isBadRequest());
        // 제목은 100자까지
        create(planner, event("가".repeat(101), "TEAM", null, null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("제목을 1 ~ 100자로 입력해 주세요."));
        create(planner, event("가".repeat(100), "TEAM", null, null)).andExpect(status().isCreated());
        create(planner, event("회의", "TEAM", null, null).replace("\"endDate\": \"" + DAY, "\"endDate\": \"2026-11-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("끝나는 날짜는 시작 날짜보다 빠를 수 없습니다."));
        perform(get("/api/v1/projects/" + projectId + "/calendar?from=2026-01-01&to=2026-12-31"), planner)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SCHEDULE_400_RANGE_TOO_LONG"));
        perform(get("/api/v1/projects/" + projectId + "/calendar?from=2026-11-01&to=2026-11-30"), user("outsider", "외부인"))
                .andExpect(status().isForbidden());
    }

    private static String event(String title, String visibility, String startTime, String endTime) {
        return """
                {"title": "%s", "visibility": "%s", "startDate": "%s", "endDate": "%s", "startTime": %s, "endTime": %s}
                """.formatted(title, visibility, DAY, DAY, startTime == null ? "null" : "\"" + startTime + "\"",
                endTime == null ? "null" : "\"" + endTime + "\"");
    }

    private long issue(int issueNo, LocalDate deadline, String status, User assignee) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, deadline, assignee_id,
                                    created_at, updated_at)
                VALUES (?, ?, '이슈', 'MANUAL', 'POLICY', ?, ?, ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, issueNo, status, deadline, assignee.getId());
    }

    // 공고 → 역할 → 지원서 → 면접 시간
    private long interviewSlot() {
        long teamId = jdbcTemplate.queryForObject("SELECT team_id FROM projects WHERE project_id = ?", Long.class, projectId);
        long postId = jdbcTemplate.queryForObject(
                "INSERT INTO job_posts (team_id, status, created_at) VALUES (?, 'OPEN', now()) RETURNING job_post_id",
                Long.class, teamId);
        long roleId = jdbcTemplate.queryForObject(
                "INSERT INTO job_post_roles (job_post_id, role, headcount) VALUES (?, 'QA', 1) RETURNING job_post_role_id",
                Long.class, postId);
        long applicationId = jdbcTemplate.queryForObject("""
                INSERT INTO applications (job_post_role_id, applicant_id, status, consent_at, created_at)
                VALUES (?, ?, 'INTERVIEW', now(), now()) RETURNING application_id
                """, Long.class, roleId, developer.getId());
        return jdbcTemplate.queryForObject("""
                INSERT INTO interview_slots (application_id, start_at, duration_min, mode, status)
                VALUES (?, now(), 30, 'ONLINE', 'SELECTED') RETURNING interview_slot_id
                """, Long.class, applicationId);
    }

    private ResultActions calendar(User user, String extra) throws Exception {
        return perform(get("/api/v1/projects/" + projectId + "/calendar?from=2026-11-01&to=2026-11-30" + extra), user);
    }

    private ResultActions create(User user, String body) throws Exception {
        return perform(post("/api/v1/projects/" + projectId + "/events").contentType(MediaType.APPLICATION_JSON)
                .content(body), user);
    }

    private ResultActions update(User user, long eventId, String body) throws Exception {
        return perform(patch("/api/v1/events/" + eventId).contentType(MediaType.APPLICATION_JSON).content(body), user);
    }

    private long eventId(ResultActions result) throws Exception {
        return data(result).get("eventId").asLong();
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
