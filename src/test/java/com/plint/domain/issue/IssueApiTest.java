package com.plint.domain.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.security.jwt.JwtTokenProvider;
import com.plint.global.util.KstTime;

/**
 * 이슈 목록 (ISS-01) · 올리기 (ISS-02) · 상세 (ISS-03) · 변경 (ISS-04) · 요구사항 검색 (ISS-12).
 * 팀: 대표(관리자 기획자) · 나중에 합류한 관리자 기획자 · 관리자 개발자 · QA 멤버
 */
@SpringBootTest
@AutoConfigureMockMvc
class IssueApiTest {

    private static final String DOMAIN = "@issue.test.plint";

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
    private User planner;
    private User developer;
    private User qa;
    private long teamId;
    private long projectId;
    private long versionId;
    private long r1;
    private long r2;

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
                .param("text", "2. 주문\n주문 취소 정책")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))));
        projectId = created.get("projectId").asLong();
        versionId = created.get("versionId").asLong();
        jdbcTemplate.update("UPDATE document_versions SET status = 'READY' WHERE document_version_id = ?", versionId);

        planner = member("planner", "이기획", "PLANNER", true);
        developer = member("dev", "정개발", "BACKEND", true);
        qa = member("qa", "오큐에이", "QA", false);

        r1 = requirement(1, "{POLICY}", "주문 취소는 픽업 2시간 전까지 할 수 있다.", 10);
        r2 = requirement(2, "{UX}", "취소 기한이 지나면 취소 버튼을 숨긴다.", 40);
    }

    @AfterEach
    void cleanUp() {
        String users = "SELECT user_id FROM users WHERE email LIKE '%" + DOMAIN + "'";
        List<Long> teamIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT team_id FROM team_members WHERE user_id IN (" + users + ")", Long.class);
        for (Long id : teamIds) {
            String projects = "SELECT project_id FROM projects WHERE team_id = " + id;
            String issues = "SELECT issue_id FROM issues WHERE project_id IN (" + projects + ")";
            String requirements = "SELECT requirement_id FROM requirements WHERE project_id IN (" + projects + ")";
            jdbcTemplate.update("DELETE FROM notifications WHERE team_id = ?", id);
            jdbcTemplate.update("DELETE FROM decisions WHERE issue_id IN (" + issues + ")");
            jdbcTemplate.update("DELETE FROM issues WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM tasks WHERE project_id IN (" + projects + ")");
            jdbcTemplate.update("DELETE FROM requirement_revisions WHERE requirement_id IN (" + requirements + ")");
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

    // ---- ISS-02 이슈 올리기

    @Test
    void 요구사항_없는_개발_이슈는_관리자_개발자에게_맡기고_알린다() throws Exception {
        long issueId = data(create(qa, """
                {"title": "주문 목록이 느려요", "issueType": "DEV", "description": "  100건 넘으면 3초  "}
                """)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.label").value("I-01"))
                .andExpect(jsonPath("$.data.status").value("DISCUSSION"))
                .andExpect(jsonPath("$.data.assignee.userId").value(developer.getId()))
                .andExpect(jsonPath("$.data.assignee.name").value("정개발"))).get("issueId").asLong();

        Map<String, Object> issue = jdbcTemplate.queryForMap("""
                SELECT source, issue_type, requester_id, detected_version_id, description FROM issues WHERE issue_id = ?
                """, issueId);
        assertThat(issue).containsEntry("source", "MANUAL").containsEntry("issue_type", "DEV")
                .containsEntry("requester_id", qa.getId()).containsEntry("detected_version_id", versionId)
                .containsEntry("description", "100건 넘으면 3초");
        assertThat(notifications(developer)).containsExactly("ISSUE_ASSIGNED");
    }

    @Test
    void 요구사항이_걸리면_미결_이슈가_적은_관리자_기획자에게_같은_요구사항_중복은_막는다() throws Exception {
        // 대표가 미결 이슈 1개를 맡고 있어서 나중에 합류한 기획자에게
        openIssue(1, owner);
        create(qa, "{\"title\": \"취소 기한 다시 보기\", \"issueType\": \"DESIGN\", \"requirementIds\": [" + r2 + "]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.label").value("I-02"))
                .andExpect(jsonPath("$.data.assignee.userId").value(planner.getId()));

        create(developer, "{\"title\": \"버튼 숨김 문제\", \"issueType\": \"DEV\", \"requirementIds\": [" + r2 + ", " + r1 + "]}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_OPEN_ISSUE_EXISTS"))
                .andExpect(jsonPath("$.message").value(containsString("I-02")));
    }

    @Test
    void 담당자를_고르면_그_사람에게_본인이면_알리지_않는다() throws Exception {
        create(owner, "{\"title\": \"정책 확인\", \"issueType\": \"POLICY\", \"assigneeId\": " + owner.getId() + "}")
                .andExpect(jsonPath("$.data.assignee.userId").value(owner.getId()));
        assertThat(notifications(owner)).isEmpty();

        create(developer, "{\"title\": \"아무도 안 맞음\", \"issueType\": \"QA\", \"assigneeId\": " + userId("outsider") + "}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void 원문에서_고른_문장과_제안_문장을_저장한다() throws Exception {
        long issueId = data(create(qa, """
                {"title": "취소 기한 바꾸자", "issueType": "POLICY",
                 "quote": {"versionId": %d, "start": 10, "end": 30, "text": "주문 취소는 픽업 2시간 전까지 할 수 있다.",
                           "proposedText": "주문 취소는 픽업 3시간 전까지 할 수 있다."}}
                """.formatted(versionId)).andExpect(status().isCreated())).get("issueId").asLong();

        detail(issueId, qa)
                .andExpect(jsonPath("$.data.quote.versionId").value(versionId))
                .andExpect(jsonPath("$.data.quote.start").value(10))
                .andExpect(jsonPath("$.data.quote.end").value(30))
                .andExpect(jsonPath("$.data.quote.text").value("주문 취소는 픽업 2시간 전까지 할 수 있다."))
                .andExpect(jsonPath("$.data.quote.proposedText").value("주문 취소는 픽업 3시간 전까지 할 수 있다."));

        // 새 버전이 올라오면 이전 버전 문장은 고를 수 없음
        jdbcTemplate.update("""
                INSERT INTO document_versions (project_id, major, minor, source, content, status, created_by, created_at)
                VALUES (?, 1, 1, 'UPLOAD', '{"type": "doc", "content": []}', 'READY', ?, now())
                """, projectId, owner.getId());
        create(qa, """
                {"title": "옛 문장", "issueType": "POLICY", "quote": {"versionId": %d, "start": 1, "end": 5, "text": "옛"}}
                """.formatted(versionId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOC_409_NOT_LATEST_VERSION"));
    }

    @Test
    void 고른_문장과_겹치는_요구사항을_자동으로_연결한다() throws Exception {
        // R-01 = 10 ~ 35, R-02 = 40 ~ 62
        long r3 = requirement(3, "{UX}", "주문 목록은 최신순으로 보여 준다.", 70);

        // 20 ~ 45를 고르면 R-01 · R-02와 겹침. 직접 고른 R-03 · R-02 뒤에 붙고 R-02 중복은 하나로
        long issueId = data(create(qa, """
                {"title": "취소 기한 · 버튼", "issueType": "POLICY", "requirementIds": [%d, %d],
                 "quote": {"versionId": %d, "start": 20, "end": 45, "text": "2시간 전까지 할 수 있다. 취소"}}
                """.formatted(r3, r2, versionId)).andExpect(status().isCreated())).get("issueId").asLong();
        assertThat(jdbcTemplate.queryForList("SELECT requirement_id FROM issue_requirements WHERE issue_id = ?",
                Long.class, issueId)).containsExactlyInAnyOrder(r1, r2, r3);

        // 끝 위치는 포함하지 않음: 35 ~ 40은 아무 요구사항과도 안 겹침
        long none = data(create(qa, """
                {"title": "사이 문장", "issueType": "POLICY",
                 "quote": {"versionId": %d, "start": 35, "end": 40, "text": "사이"}}
                """.formatted(versionId)).andExpect(status().isCreated())).get("issueId").asLong();
        assertThat(jdbcTemplate.queryForList("SELECT requirement_id FROM issue_requirements WHERE issue_id = ?",
                Long.class, none)).isEmpty();
    }

    @Test
    void 자동으로_연결한_요구사항까지_합쳐_5개를_넘으면_막는다() throws Exception {
        long r3 = requirement(3, "{POLICY}", "문장3", 100);
        long r4 = requirement(4, "{POLICY}", "문장4", 110);
        long r5 = requirement(5, "{POLICY}", "문장5", 120);
        long r6 = requirement(6, "{POLICY}", "문장6", 130);
        // 직접 고른 4개 + 고른 문장(10 ~ 45)에 걸린 R-01 · R-02 = 6개
        create(qa, """
                {"title": "많음", "issueType": "POLICY", "requirementIds": [%d, %d, %d, %d],
                 "quote": {"versionId": %d, "start": 10, "end": 45, "text": "주문 취소는"}}
                """.formatted(r3, r4, r5, r6, versionId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("최대 5개")));
    }

    @Test
    void 올리기_입력_검사() throws Exception {
        create(qa, "{\"title\": \"  \", \"issueType\": \"DEV\"}").andExpect(status().isBadRequest());
        create(qa, "{\"title\": \"" + "가".repeat(201) + "\", \"issueType\": \"DEV\"}").andExpect(status().isBadRequest());
        create(qa, "{\"title\": \"제목\"}").andExpect(status().isBadRequest());
        create(qa, "{\"title\": \"제목\", \"issueType\": \"BUG\"}").andExpect(status().isBadRequest());
        create(qa, "{\"title\": \"제목\", \"issueType\": \"DEV\", \"requirementIds\": [999999999]}")
                .andExpect(status().isBadRequest());
        create(qa, "{\"title\": \"제목\", \"issueType\": \"DEV\", \"requirementIds\": [1, 2, 3, 4, 5, 6]}")
                .andExpect(status().isBadRequest());
        create(qa, "{\"title\": \"제목\", \"issueType\": \"DEV\", \"deadline\": \"" + today().minusDays(1) + "\"}")
                .andExpect(status().isBadRequest());
        create(qa, "{\"title\": \"제목\", \"issueType\": \"DEV\", \"feedbackId\": 999999999}")
                .andExpect(status().isBadRequest());
        create(user("outsider", "외부인"), "{\"title\": \"제목\", \"issueType\": \"DEV\"}").andExpect(status().isForbidden());
    }

    // ---- ISS-01 이슈 목록

    @Test
    void 탭별로_거르고_결정_기한이_가까운_순으로_돌려준다() throws Exception {
        long late = data(create(qa, "{\"title\": \"늦은 기한\", \"issueType\": \"DEV\", \"deadline\": \"" + today().plusDays(5) + "\"}"))
                .get("issueId").asLong();
        long soon = data(create(owner, "{\"title\": \"오늘 마감 취소\", \"issueType\": \"POLICY\", \"requirementIds\": [" + r1
                + "], \"deadline\": \"" + today() + "\"}")).get("issueId").asLong();
        long noDeadline = data(create(owner, "{\"title\": \"기한 없음\", \"issueType\": \"PLANNING\"}")).get("issueId").asLong();
        long decided = openIssue(9, owner);
        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED', source = 'AI', requester_id = NULL WHERE issue_id = ?", decided);
        requestOpinion(late, qa);

        list(qa, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tabs.PENDING").value(3))
                .andExpect(jsonPath("$.data.tabs.DECIDED").value(1))
                .andExpect(jsonPath("$.data.tabs.MINE").value(1))
                .andExpect(jsonPath("$.data.tabs.REQUESTED_TO_ME").value(1))
                .andExpect(jsonPath("$.data.tabs.ALL").value(4))
                .andExpect(jsonPath("$.data.items[*].issueId", contains((int) soon, (int) late, (int) noDeadline)))
                .andExpect(jsonPath("$.data.items[0].label").value("I-02"))
                .andExpect(jsonPath("$.data.items[0].dDay").value(0))
                .andExpect(jsonPath("$.data.items[0].issueType").value("POLICY"))
                .andExpect(jsonPath("$.data.items[0].assignee.userId").value(owner.getId()))
                .andExpect(jsonPath("$.data.items[0].requester.kind").value("MEMBER"))
                .andExpect(jsonPath("$.data.items[0].requester.name").value("한서윤"))
                .andExpect(jsonPath("$.data.items[1].dDay").value(5))
                .andExpect(jsonPath("$.data.items[2].dDay").doesNotExist())
                .andExpect(jsonPath("$.data.totalElements").value(3));

        list(qa, "?tab=DECIDED").andExpect(jsonPath("$.data.items[*].issueId", contains((int) decided)));
        list(qa, "?tab=MINE").andExpect(jsonPath("$.data.items[*].issueId", contains((int) late)));
        list(qa, "?tab=REQUESTED_TO_ME").andExpect(jsonPath("$.data.items[*].issueId", contains((int) late)));
        list(qa, "?tab=ALL&source=AI")
                .andExpect(jsonPath("$.data.items[*].issueId", contains((int) decided)))
                .andExpect(jsonPath("$.data.items[0].requester.kind").value("AI"))
                .andExpect(jsonPath("$.data.tabs.ALL").value(1));
        list(qa, "?q=취소").andExpect(jsonPath("$.data.items[*].issueId", contains((int) soon)));
        list(qa, "?q=R-01").andExpect(jsonPath("$.data.items[*].issueId", contains((int) soon)));
        list(qa, "?q=I-02").andExpect(jsonPath("$.data.items[*].issueId", contains((int) soon)));
        list(qa, "?q=i2").andExpect(jsonPath("$.data.items[*].issueId", contains((int) soon)));
        list(qa, "?requirementId=" + r1).andExpect(jsonPath("$.data.items[*].issueId", contains((int) soon)));
        list(qa, "?size=1&page=2")
                .andExpect(jsonPath("$.data.items[*].issueId", contains((int) late)))
                .andExpect(jsonPath("$.data.totalPages").value(3));
    }

    @Test
    void 의견_요청_중_탭은_REQUESTING_이슈만_돌려준다() throws Exception {
        long requesting = data(create(owner, "{\"title\": \"의견 받는 중\", \"issueType\": \"POLICY\"}")).get("issueId").asLong();
        long aiRequesting = data(create(owner, "{\"title\": \"AI 의견 받는 중\", \"issueType\": \"DEV\"}")).get("issueId").asLong();
        data(create(qa, "{\"title\": \"논의 중\", \"issueType\": \"DEV\"}"));
        jdbcTemplate.update("UPDATE issues SET status = 'REQUESTING' WHERE issue_id IN (?, ?)", requesting, aiRequesting);
        jdbcTemplate.update("UPDATE issues SET source = 'AI', requester_id = NULL WHERE issue_id = ?", aiRequesting);

        list(owner, "?tab=REQUESTING")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tabs.REQUESTING").value(2))
                .andExpect(jsonPath("$.data.tabs.PENDING").value(3))
                .andExpect(jsonPath("$.data.items[*].issueId", containsInAnyOrder((int) requesting, (int) aiRequesting)))
                .andExpect(jsonPath("$.data.items[*].status", everyItem(is("REQUESTING"))));
        list(owner, "?tab=REQUESTING&source=AI")
                .andExpect(jsonPath("$.data.tabs.REQUESTING").value(1))
                .andExpect(jsonPath("$.data.items[*].issueId", contains((int) aiRequesting)));
        list(owner, "?tab=REQUESTING&q=논의").andExpect(jsonPath("$.data.tabs.REQUESTING").value(0));
    }

    @Test
    void 필터는_같은_칸_안은_OR_칸끼리_AND로_탭_안에서_좁힌다() throws Exception {
        long contradiction = openIssue(11, qa);
        long missing = openIssue(12, owner);
        long noAssignee = openIssue(13, owner);
        long held = openIssue(14, qa);
        long decided = openIssue(15, qa);
        jdbcTemplate.update("UPDATE issues SET source = 'AI', issue_type = 'POLICY', detect_type = 'CONTRADICTION', "
                + "severity = 'HIGH' WHERE issue_id = ?", contradiction);
        jdbcTemplate.update("UPDATE issues SET source = 'AI', issue_type = 'DEV', detect_type = 'MISSING', "
                + "severity = 'LOW' WHERE issue_id = ?", missing);
        jdbcTemplate.update("UPDATE issues SET assignee_id = NULL WHERE issue_id = ?", noAssignee);
        jdbcTemplate.update("UPDATE issues SET status = 'HELD' WHERE issue_id = ?", held);
        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", decided);

        // 타입 · 유형 · 심각도: 같은 칸 여러 값은 OR (반복 · 쉼표 둘 다)
        list(qa, "?issueType=POLICY&issueType=DEV")
                .andExpect(jsonPath("$.data.items[*].issueId", containsInAnyOrder((int) contradiction, (int) missing)));
        list(qa, "?detectType=contradiction,MISSING")
                .andExpect(jsonPath("$.data.items[*].issueId", containsInAnyOrder((int) contradiction, (int) missing)));
        list(qa, "?severity=HIGH").andExpect(jsonPath("$.data.items[*].issueId", contains((int) contradiction)));
        // 칸끼리는 AND
        list(qa, "?issueType=POLICY,DEV&severity=LOW").andExpect(jsonPath("$.data.items[*].issueId", contains((int) missing)));

        // 담당자: 나 · 없음 · userId
        list(qa, "?assignee=me")
                .andExpect(jsonPath("$.data.items[*].issueId", containsInAnyOrder((int) contradiction, (int) held)));
        list(qa, "?assignee=none").andExpect(jsonPath("$.data.items[*].issueId", contains((int) noAssignee)));
        list(qa, "?assignee=" + owner.getId() + ",none")
                .andExpect(jsonPath("$.data.items[*].issueId", containsInAnyOrder((int) missing, (int) noAssignee)));

        // 상태는 탭 안에서 더 좁히고, tabs 개수에도 적용
        list(qa, "?status=HELD")
                .andExpect(jsonPath("$.data.items[*].issueId", contains((int) held)))
                .andExpect(jsonPath("$.data.tabs.PENDING").value(1))
                .andExpect(jsonPath("$.data.tabs.ALL").value(1));
        list(qa, "?status=APPROVED").andExpect(jsonPath("$.data.totalElements").value(0));
        list(qa, "?tab=ALL&status=APPROVED,HELD&assignee=me")
                .andExpect(jsonPath("$.data.items[*].issueId", containsInAnyOrder((int) held, (int) decided)))
                .andExpect(jsonPath("$.data.tabs.ALL").value(2))
                .andExpect(jsonPath("$.data.tabs.PENDING").value(1));
    }

    @Test
    void 필터_값이_틀리면_400() throws Exception {
        list(qa, "?issueType=BUG").andExpect(status().isBadRequest());
        list(qa, "?detectType=TYPO").andExpect(status().isBadRequest());
        list(qa, "?severity=URGENT").andExpect(status().isBadRequest());
        list(qa, "?status=DONE").andExpect(status().isBadRequest());
        list(qa, "?assignee=someone").andExpect(status().isBadRequest());
    }

    @Test
    void 목록_입력_검사와_권한() throws Exception {
        list(qa, "?tab=DONE").andExpect(status().isBadRequest());
        list(qa, "?source=SLACK").andExpect(status().isBadRequest());
        list(qa, "?size=0").andExpect(status().isBadRequest());
        list(user("outsider", "외부인"), "").andExpect(status().isForbidden());
    }

    // ---- ISS-03 이슈 상세

    @Test
    void 상세는_요구사항_의견_막힌_태스크와_버튼_권한을_돌려준다() throws Exception {
        long issueId = data(create(planner, "{\"title\": \"취소 기한 ↔ 버튼\", \"issueType\": \"POLICY\", \"requirementIds\": ["
                + r1 + ", " + r2 + "], \"deadline\": \"" + today().plusDays(3) + "\"}")).get("issueId").asLong();
        long request = requestOpinion(issueId, qa);
        long answeredId = addOpinion(request, developer, "버튼만 숨기면 API로 취소돼요.");
        jdbcTemplate.update("""
                INSERT INTO tasks (project_id, task_no, requirement_id, title, status, created_via, created_at, updated_at)
                VALUES (?, 8, ?, '취소 API', 'TODO', 'AI', now(), now()), (?, 9, ?, '끝난 일', 'DONE', 'AI', now(), now())
                """, projectId, r1, projectId, r1);

        detail(issueId, qa)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.label").value("I-01"))
                .andExpect(jsonPath("$.data.title").value("취소 기한 ↔ 버튼"))
                .andExpect(jsonPath("$.data.issueType").value("POLICY"))
                .andExpect(jsonPath("$.data.status").value("DISCUSSION"))
                .andExpect(jsonPath("$.data.source").value("MANUAL"))
                .andExpect(jsonPath("$.data.requirements[0].label").value("R-01"))
                .andExpect(jsonPath("$.data.requirements[0].text").value("주문 취소는 픽업 2시간 전까지 할 수 있다."))
                .andExpect(jsonPath("$.data.requirements[1].label").value("R-02"))
                .andExpect(jsonPath("$.data.opinions.answered").value(1))
                .andExpect(jsonPath("$.data.opinions.requested").value(2))
                .andExpect(jsonPath("$.data.opinions.items[0].opinionId").value(answeredId))
                .andExpect(jsonPath("$.data.opinions.items[0].opinionRequestId").value(request))
                .andExpect(jsonPath("$.data.opinions.items[0].name").value("정개발"))
                .andExpect(jsonPath("$.data.opinions.items[0].jobs[0]").value("BACKEND"))
                .andExpect(jsonPath("$.data.opinions.items[0].body").value("버튼만 숨기면 API로 취소돼요."))
                .andExpect(jsonPath("$.data.opinions.items[0].editable").value(false))
                // 보낸 요청: 내용 · 받은 사람(보낸 순)과 답했는지
                .andExpect(jsonPath("$.data.opinions.requests.length()").value(1))
                .andExpect(jsonPath("$.data.opinions.requests[0].opinionRequestId").value(request))
                .andExpect(jsonPath("$.data.opinions.requests[0].requestedBy").value("한서윤"))
                .andExpect(jsonPath("$.data.opinions.requests[0].content").value("의견 부탁해요"))
                .andExpect(jsonPath("$.data.opinions.requests[0].requestedAt").exists())
                .andExpect(jsonPath("$.data.opinions.requests[0].recipients[0].userId").value(qa.getId()))
                .andExpect(jsonPath("$.data.opinions.requests[0].recipients[0].answered").value(false))
                .andExpect(jsonPath("$.data.opinions.requests[0].recipients[1].name").value("정개발"))
                .andExpect(jsonPath("$.data.opinions.requests[0].recipients[1].jobs[0]").value("BACKEND"))
                .andExpect(jsonPath("$.data.opinions.requests[0].recipients[1].answered").value(true))
                .andExpect(jsonPath("$.data.requester.userId").value(planner.getId()))
                .andExpect(jsonPath("$.data.blockedTasks", contains("T-08")))
                .andExpect(jsonPath("$.data.myRequest.requestedBy").value("한서윤"))
                .andExpect(jsonPath("$.data.myRequest.content").value("의견 부탁해요"))
                .andExpect(jsonPath("$.data.myRequest.answered").value(false))
                .andExpect(jsonPath("$.data.decision").doesNotExist())
                .andExpect(jsonPath("$.data.permissions.canDecide").value(false))
                .andExpect(jsonPath("$.data.permissions.canRequestOpinion").value(false))
                .andExpect(jsonPath("$.data.permissions.canWriteOpinion").value(true));

        // 요구사항이 걸린 이슈는 관리자 기획자만 결정, 관리자 개발자는 의견 요청만
        detail(issueId, owner).andExpect(jsonPath("$.data.permissions.canDecide").value(true));
        detail(issueId, developer)
                .andExpect(jsonPath("$.data.permissions.canDecide").value(false))
                .andExpect(jsonPath("$.data.permissions.canRequestOpinion").value(true))
                .andExpect(jsonPath("$.data.opinions.items[0].editable").value(true));
    }

    @Test
    void 결정된_이슈는_결정_내용을_보여주고_버튼은_모두_끈다() throws Exception {
        long issueId = data(create(owner, "{\"title\": \"개발 이슈\", \"issueType\": \"DEV\"}")).get("issueId").asLong();
        detail(issueId, developer).andExpect(jsonPath("$.data.permissions.canDecide").value(true));

        jdbcTemplate.update("UPDATE issues SET status = 'REJECTED' WHERE issue_id = ?", issueId);
        jdbcTemplate.update("""
                INSERT INTO decisions (issue_id, result, reason, decided_by, decided_at)
                VALUES (?, 'REJECTED', '지금 범위가 아님', ?, '2026-10-20 15:00:00+09')
                """, issueId, owner.getId());

        detail(issueId, owner)
                .andExpect(jsonPath("$.data.decision.result").value("REJECTED"))
                .andExpect(jsonPath("$.data.decision.reason").value("지금 범위가 아님"))
                .andExpect(jsonPath("$.data.decision.decidedBy").value("한서윤"))
                .andExpect(jsonPath("$.data.decision.decidedAt").value("2026-10-20T15:00:00+09:00"))
                .andExpect(jsonPath("$.data.blockedTasks.length()").value(0))
                .andExpect(jsonPath("$.data.permissions.canDecide").value(false))
                .andExpect(jsonPath("$.data.permissions.canRequestOpinion").value(false));
        detail(999999999L, owner)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ISSUE_404_NOT_FOUND"));
        detail(issueId, user("outsider", "외부인")).andExpect(status().isForbidden());
    }

    // ---- ISS-04 담당자 · 기한 · 타입 변경

    @Test
    void 관리자는_보낸_칸만_바꾸고_새_담당자에게_알린다() throws Exception {
        long issueId = data(create(qa, "{\"title\": \"정책 확인\", \"issueType\": \"POLICY\"}")).get("issueId").asLong();
        LocalDate deadline = today().plusDays(7);

        update(issueId, owner, "{\"assigneeId\": " + developer.getId() + ", \"deadline\": \"" + deadline + "\", \"issueType\": \"DEV\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.issueId").value(issueId))
                .andExpect(jsonPath("$.data.assignee.userId").value(developer.getId()))
                .andExpect(jsonPath("$.data.assignee.name").value("정개발"))
                .andExpect(jsonPath("$.data.deadline").value(deadline.toString()))
                .andExpect(jsonPath("$.data.issueType").value("DEV"));
        assertThat(notifications(developer)).containsExactly("ISSUE_ASSIGNED");

        update(issueId, developer, "{\"issueType\": \"QA\"}")
                .andExpect(jsonPath("$.data.issueType").value("QA"))
                .andExpect(jsonPath("$.data.assignee.userId").value(developer.getId()))
                .andExpect(jsonPath("$.data.deadline").value(deadline.toString()));
    }

    @Test
    void 변경_입력_검사와_권한() throws Exception {
        long issueId = data(create(qa, "{\"title\": \"정책 확인\", \"issueType\": \"POLICY\"}")).get("issueId").asLong();

        update(issueId, qa, "{\"issueType\": \"DEV\"}").andExpect(status().isForbidden());
        update(issueId, owner, "{}").andExpect(status().isBadRequest());
        update(issueId, owner, "{\"issueType\": \"BUG\"}").andExpect(status().isBadRequest());
        update(issueId, owner, "{\"deadline\": \"" + today().minusDays(1) + "\"}").andExpect(status().isBadRequest());
        update(issueId, owner, "{\"assigneeId\": " + userId("outsider") + "}").andExpect(status().isBadRequest());

        jdbcTemplate.update("UPDATE issues SET status = 'APPROVED' WHERE issue_id = ?", issueId);
        update(issueId, owner, "{\"issueType\": \"DEV\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ISSUE_409_ALREADY_DECIDED"));
    }

    // ---- ISS-12 요구사항 검색

    @Test
    void 요구사항_검색은_직무와_상관없이_팀_멤버_누구나() throws Exception {
        mockMvc.perform(get("/api/v1/projects/" + projectId + "/requirements/search?q=취소 버튼")
                        .header(HttpHeaders.AUTHORIZATION, bearer(qa)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].requirementId").value(r2))
                .andExpect(jsonPath("$.data.items[0].label").value("R-02"))
                .andExpect(jsonPath("$.data.items[0].section").value("2. 주문"));
        mockMvc.perform(get("/api/v1/projects/" + projectId + "/requirements/search?q=취소")
                        .header(HttpHeaders.AUTHORIZATION, bearer(qa)))
                .andExpect(jsonPath("$.data.items[*].label", contains("R-01", "R-02")));
        mockMvc.perform(get("/api/v1/projects/" + projectId + "/requirements/search?q=")
                        .header(HttpHeaders.AUTHORIZATION, bearer(qa)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/projects/" + projectId + "/requirements/search?q=취소")
                        .header(HttpHeaders.AUTHORIZATION, bearer(user("outsider", "외부인"))))
                .andExpect(status().isForbidden());
    }

    private long requirement(int reqNo, String fields, String text, int start) {
        long id = jdbcTemplate.queryForObject("""
                INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                VALUES (?, ?, CAST(? AS text[]), 'MUST', false, 'AI', now()) RETURNING requirement_id
                """, Long.class, projectId, reqNo, fields);
        jdbcTemplate.update("""
                INSERT INTO requirement_revisions (requirement_id, document_version_id, section_title, text, start_offset, end_offset, created_at)
                VALUES (?, ?, '2. 주문', ?, ?, ?, now())
                """, id, versionId, text, start, start + text.length());
        return id;
    }

    // 요구사항 없이 바로 넣는 미결 이슈
    private long openIssue(int issueNo, User assignee) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO issues (project_id, issue_no, title, source, issue_type, status, assignee_id, created_at, updated_at)
                VALUES (?, ?, '미리 있던 이슈', 'MANUAL', 'PLANNING', 'DISCUSSION', ?, now(), now()) RETURNING issue_id
                """, Long.class, projectId, issueNo, assignee.getId());
    }

    // 대표가 to에게 의견을 요청 (아직 답 안 함)
    private long requestOpinion(long issueId, User to) {
        long requestId = jdbcTemplate.queryForObject("""
                INSERT INTO opinion_requests (issue_id, requested_by, content, created_at) VALUES (?, ?, '의견 부탁해요', now())
                RETURNING opinion_request_id
                """, Long.class, issueId, owner.getId());
        jdbcTemplate.update("INSERT INTO opinions (opinion_request_id, user_id) VALUES (?, ?)", requestId, to.getId());
        return requestId;
    }

    private long addOpinion(long requestId, User by, String body) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO opinions (opinion_request_id, user_id, body, answered_at) VALUES (?, ?, ?, now()) RETURNING opinion_id
                """, Long.class, requestId, by.getId(), body);
    }

    private List<String> notifications(User user) {
        return jdbcTemplate.queryForList("SELECT type FROM notifications WHERE user_id = ? AND team_id = ?",
                String.class, user.getId(), teamId);
    }

    private long userId(String localPart) {
        return user(localPart, localPart).getId();
    }

    private static LocalDate today() {
        return LocalDate.now(KstTime.ZONE);
    }

    private ResultActions create(User user, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/projects/" + projectId + "/issues")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions list(User user, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/projects/" + projectId + "/issues" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions detail(long issueId, User user) throws Exception {
        return mockMvc.perform(get("/api/v1/issues/" + issueId).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private ResultActions update(long issueId, User user, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/issues/" + issueId)
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    // 대표보다 나중에 합류한 멤버
    private User member(String localPart, String name, String job, boolean admin) {
        User user = user(localPart, name);
        Long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, joined_at, created_at)
                VALUES (?, ?, ?, false, 'ACTIVE', now() + interval '1 minute', now()) RETURNING team_member_id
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
}
