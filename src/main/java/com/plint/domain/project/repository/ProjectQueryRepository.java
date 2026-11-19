package com.plint.domain.project.repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.project.dto.HomeResponse.ChangeNotice;
import com.plint.domain.project.dto.HomeResponse.IssueToDecide;
import com.plint.domain.project.dto.HomeResponse.NextInterview;
import com.plint.domain.project.dto.HomeResponse.OpinionRequest;
import com.plint.domain.project.dto.HomeResponse.Recruiting;
import com.plint.domain.project.dto.ProjectSummaryResponse;

/**
 * 프로젝트 목록 · 홈에 필요한 여러 테이블 조회 (기획서 · 알림 · 모집 엔티티가 생기기 전이라 SQL로 조회)
 */
@Repository
@RequiredArgsConstructor
public class ProjectQueryRepository {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final JdbcClient jdbcClient;

    /**
     * 최근에 만든 순. 최신 버전은 v{major}, 작은 버전이 있으면 v{major}.{minor}. 삭제한 프로젝트는 빼고, 숨긴 프로젝트는 includeHidden일 때만
     */
    public List<ProjectSummaryResponse> findProjects(Long teamId, boolean includeHidden) {
        return jdbcClient.sql("""
                        SELECT p.project_id, p.name, p.hidden_at IS NOT NULL AS hidden, v.major, v.minor
                        FROM projects p
                        LEFT JOIN LATERAL (
                            SELECT dv.major, dv.minor FROM document_versions dv
                            WHERE dv.project_id = p.project_id
                            ORDER BY dv.major DESC, dv.minor DESC
                            LIMIT 1
                        ) v ON true
                        WHERE p.team_id = :teamId AND p.deleted_at IS NULL AND (:includeHidden OR p.hidden_at IS NULL)
                        ORDER BY p.created_at DESC, p.project_id DESC
                        """)
                .param("teamId", teamId)
                .param("includeHidden", includeHidden)
                .query((rs, rowNum) -> {
                    Integer major = rs.getObject("major", Integer.class);
                    int minor = rs.getInt("minor");
                    String version = major == null ? null : (minor == 0 ? "v" + major : "v" + major + "." + minor);
                    return new ProjectSummaryResponse(rs.getLong("project_id"), rs.getString("name"), version,
                            rs.getBoolean("hidden"));
                })
                .list();
    }

    public boolean hasDocument(Long projectId) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM document_versions WHERE project_id = :projectId)")
                .param("projectId", projectId)
                .query(Boolean.class)
                .single();
    }

    /**
     * 초대를 보냈거나, 이미 다른 멤버가 들어왔으면 초대를 한 것으로 봄
     */
    public boolean hasInvitedSomeone(Long teamId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM team_invites WHERE team_id = :teamId)
                            OR (SELECT COUNT(*) FROM team_members WHERE team_id = :teamId AND status <> 'REMOVED') > 1
                        """)
                .param("teamId", teamId)
                .query(Boolean.class)
                .single();
    }

    public String findOwnerName(Long teamId) {
        return jdbcClient.sql("""
                        SELECT u.name FROM team_members tm JOIN users u ON u.user_id = tm.user_id
                        WHERE tm.team_id = :teamId AND tm.is_owner
                        """)
                .param("teamId", teamId)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    public int countUnreadDecisionNotices(Long userId, Long teamId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM notifications
                        WHERE user_id = :userId AND team_id = :teamId AND type = 'DECISION_DONE' AND read_at IS NULL
                        """)
                .param("userId", userId)
                .param("teamId", teamId)
                .query(Integer.class)
                .single();
    }

    /**
     * 가장 최근의 안 읽은 결정 완료 알림 ("기획이 바뀌었어요")
     */
    public Optional<ChangeNotice> findLatestChangeNotice(Long userId, Long teamId) {
        return jdbcClient.sql("""
                        SELECT notification_id, payload ->> 'label' AS label, payload ->> 'text' AS text
                        FROM notifications
                        WHERE user_id = :userId AND team_id = :teamId AND type = 'DECISION_DONE' AND read_at IS NULL
                        ORDER BY created_at DESC, notification_id DESC
                        LIMIT 1
                        """)
                .param("userId", userId)
                .param("teamId", teamId)
                .query((rs, rowNum) -> new ChangeNotice(
                        rs.getLong("notification_id"), rs.getString("label"), rs.getString("text")))
                .optional();
    }

    /**
     * 모집 중인 공고가 있을 때만. 새 지원자 = 지원 완료(APPLIED) 상태, 오늘 면접 = 확정된(SELECTED) 시간이 오늘
     */
    public Optional<Recruiting> findRecruiting(Long teamId) {
        return jdbcClient.sql("""
                        SELECT
                            (SELECT COUNT(*) FROM job_posts jp WHERE jp.team_id = :teamId AND jp.status = 'OPEN') AS open_posts,
                            (SELECT COUNT(*) FROM applications a
                                 JOIN job_post_roles r ON r.job_post_role_id = a.job_post_role_id
                                 JOIN job_posts jp ON jp.job_post_id = r.job_post_id
                             WHERE jp.team_id = :teamId AND jp.status = 'OPEN' AND a.status = 'APPLIED') AS new_applicants,
                            (SELECT COUNT(*) FROM interview_slots s
                                 JOIN applications a ON a.application_id = s.application_id
                                 JOIN job_post_roles r ON r.job_post_role_id = a.job_post_role_id
                                 JOIN job_posts jp ON jp.job_post_id = r.job_post_id
                             WHERE jp.team_id = :teamId AND s.status = 'SELECTED'
                               AND (s.start_at AT TIME ZONE 'Asia/Seoul')::date = (now() AT TIME ZONE 'Asia/Seoul')::date
                            ) AS interviews_today
                        """)
                .param("teamId", teamId)
                .query((rs, rowNum) -> new Recruiting(
                        rs.getInt("open_posts"), rs.getInt("new_applicants"), rs.getInt("interviews_today"), null))
                .optional()
                .filter(recruiting -> recruiting.openPosts() > 0)
                .map(recruiting -> new Recruiting(recruiting.openPosts(), recruiting.newApplicants(),
                        recruiting.interviewsToday(), findNextInterview(teamId).orElse(null)));
    }

    /**
     * 지금 이후 확정된(SELECTED) 가장 가까운 면접. 면접관 = 그 면접 일정을 만든 사람
     */
    public Optional<NextInterview> findNextInterview(Long teamId) {
        return jdbcClient.sql("""
                        SELECT s.start_at, a.profile_snapshot ->> 'name' AS applicant, r.role, s.mode, s.location,
                               ARRAY(SELECT DISTINCT u.name FROM events e JOIN users u ON u.user_id = e.owner_id
                                     WHERE e.interview_slot_id = s.interview_slot_id) AS attendees
                        FROM interview_slots s
                        JOIN applications a ON a.application_id = s.application_id
                        JOIN job_post_roles r ON r.job_post_role_id = a.job_post_role_id
                        JOIN job_posts jp ON jp.job_post_id = r.job_post_id
                        WHERE jp.team_id = :teamId AND s.status = 'SELECTED' AND s.start_at >= now()
                        ORDER BY s.start_at LIMIT 1
                        """)
                .param("teamId", teamId)
                .query((rs, rowNum) -> new NextInterview(
                        rs.getObject("start_at", OffsetDateTime.class).atZoneSameInstant(KST).toOffsetDateTime(),
                        rs.getString("applicant"), rs.getString("role"), rs.getString("mode"), rs.getString("location"),
                        List.of((String[]) rs.getArray("attendees").getArray())))
                .optional();
    }

    private static final String OPEN_ISSUE = "i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')";

    /**
     * 결정 기한이 가까운 순 (기한 없는 이슈는 뒤, 같으면 최근 이슈 먼저)
     */
    public List<IssueToDecide> findIssuesToDecide(Long projectId, int limit) {
        return jdbcClient.sql("""
                        SELECT i.issue_id, i.issue_no, i.title, i.issue_type, i.detect_type, i.severity, i.deadline,
                               (SELECT COUNT(*) FROM issue_options io WHERE io.issue_id = i.issue_id) AS options,
                               (SELECT COUNT(*) FILTER (WHERE o.answered_at IS NOT NULL) FROM opinion_requests req
                                JOIN opinions o ON o.opinion_request_id = req.opinion_request_id
                                WHERE req.issue_id = i.issue_id) AS answered,
                               (SELECT COUNT(*) FROM opinion_requests req
                                JOIN opinions o ON o.opinion_request_id = req.opinion_request_id
                                WHERE req.issue_id = i.issue_id) AS requested,
                               (SELECT COUNT(*) FROM tasks t
                                WHERE t.requirement_id IN (SELECT ir.requirement_id FROM issue_requirements ir
                                                           WHERE ir.issue_id = i.issue_id)
                                  AND t.status IN ('TODO', 'IN_PROGRESS')) AS blocked,
                               (SELECT rr.section_title FROM issue_requirements ir
                                JOIN requirements r ON r.requirement_id = ir.requirement_id
                                JOIN requirement_revisions rr ON rr.requirement_id = r.requirement_id
                                JOIN document_versions v ON v.document_version_id = rr.document_version_id
                                WHERE ir.issue_id = i.issue_id
                                ORDER BY v.major DESC, v.minor DESC, r.req_no LIMIT 1) AS section,
                               ARRAY(SELECT u.name FROM opinion_requests req
                                     JOIN opinions o ON o.opinion_request_id = req.opinion_request_id
                                     JOIN users u ON u.user_id = o.user_id
                                     WHERE req.issue_id = i.issue_id AND o.answered_at IS NULL
                                     ORDER BY o.opinion_id) AS waiting
                        FROM issues i
                        WHERE i.project_id = :projectId AND %s
                        ORDER BY i.deadline NULLS LAST, i.issue_no DESC
                        LIMIT :limit
                        """.formatted(OPEN_ISSUE))
                .param("projectId", projectId)
                .param("limit", limit)
                .query((rs, rowNum) -> new IssueToDecide(rs.getLong("issue_id"), "I-%02d".formatted(rs.getInt("issue_no")),
                        rs.getString("title"), rs.getString("issue_type"), rs.getString("detect_type"),
                        rs.getString("severity"), rs.getDate("deadline") == null ? null : rs.getDate("deadline").toLocalDate(),
                        rs.getInt("options"), rs.getInt("answered"), rs.getInt("requested"), rs.getInt("blocked"),
                        rs.getString("section"), List.of((String[]) rs.getArray("waiting").getArray())))
                .list();
    }

    /**
     * 결정 전 이슈 수와 그중 결정 기한이 오늘이거나 지난 수 (KST)
     */
    public record OpenIssues(int open, int due) {
    }

    public OpenIssues countOpenIssues(Long projectId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) AS open,
                               COUNT(*) FILTER (WHERE i.deadline <= (now() AT TIME ZONE 'Asia/Seoul')::date) AS due
                        FROM issues i WHERE i.project_id = :projectId AND %s
                        """.formatted(OPEN_ISSUE))
                .param("projectId", projectId)
                .query((rs, rowNum) -> new OpenIssues(rs.getInt("open"), rs.getInt("due")))
                .single();
    }

    /**
     * 안 읽은 의견 답 도착 알림 중 이 프로젝트 것
     */
    public int countUnreadOpinionAnswers(Long userId, Long projectId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM notifications
                        WHERE user_id = :userId AND type = 'OPINION_ANSWERED' AND read_at IS NULL
                          AND payload ->> 'projectId' = CAST(:projectId AS text)
                        """)
                .param("userId", userId)
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    /**
     * 결정 전 이슈의 나에게 온 의견 요청. 아직 안 쓴 것 먼저, 그다음 답 기한이 가까운 순
     */
    public List<OpinionRequest> findMyOpinionRequests(Long userId, Long projectId) {
        return jdbcClient.sql("""
                        SELECT o.opinion_id, i.issue_id, i.issue_no, i.title, rb.name AS requester, req.deadline,
                               o.answered_at IS NOT NULL AS answered
                        FROM opinions o
                        JOIN opinion_requests req ON req.opinion_request_id = o.opinion_request_id
                        JOIN issues i ON i.issue_id = req.issue_id
                        JOIN users rb ON rb.user_id = req.requested_by
                        WHERE o.user_id = :userId AND i.project_id = :projectId AND %s
                        ORDER BY o.answered_at IS NOT NULL, req.deadline NULLS LAST, o.opinion_id DESC
                        """.formatted(OPEN_ISSUE))
                .param("userId", userId)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new OpinionRequest(rs.getLong("opinion_id"), rs.getLong("issue_id"),
                        "I-%02d".formatted(rs.getInt("issue_no")), rs.getString("title"), rs.getString("requester"),
                        rs.getDate("deadline") == null ? null : rs.getDate("deadline").toLocalDate(),
                        rs.getBoolean("answered")))
                .list();
    }

    /**
     * 요약 · 팀 진행 상황 (02c)에 쓰는 프로젝트 이슈 · 태스크 수
     *
     * @param blockedTasks 결정 대기 이슈가 걸린 요구사항의 열린 태스크
     */
    public record Counts(int openIssues, int totalIssues, int blockedTasks, int doneTasks, int totalTasks) {
    }

    public Counts countProgress(Long projectId) {
        return jdbcClient.sql("""
                        SELECT (SELECT COUNT(*) FROM issues i WHERE i.project_id = :projectId AND %1$s) AS open_issues,
                               (SELECT COUNT(*) FROM issues i WHERE i.project_id = :projectId) AS total_issues,
                               (SELECT COUNT(*) FROM tasks t
                                WHERE t.project_id = :projectId AND t.status IN ('TODO', 'IN_PROGRESS')
                                  AND EXISTS (SELECT 1 FROM issue_requirements ir JOIN issues i ON i.issue_id = ir.issue_id
                                              WHERE ir.requirement_id = t.requirement_id AND %1$s)) AS blocked_tasks,
                               (SELECT COUNT(*) FROM tasks t WHERE t.project_id = :projectId AND t.status = 'DONE') AS done_tasks,
                               (SELECT COUNT(*) FROM tasks t WHERE t.project_id = :projectId AND t.status <> 'CANCELED')
                                   AS total_tasks
                        """.formatted(OPEN_ISSUE))
                .param("projectId", projectId)
                .query((rs, rowNum) -> new Counts(rs.getInt("open_issues"), rs.getInt("total_issues"),
                        rs.getInt("blocked_tasks"), rs.getInt("done_tasks"), rs.getInt("total_tasks")))
                .single();
    }

    /**
     * @param fileName PDF 파일 이름 (붙여넣었으면 null)
     */
    public record FirstDocument(String fileName, LocalDate uploadedAt) {
    }

    public Optional<FirstDocument> findFirstDocument(Long projectId) {
        return jdbcClient.sql("""
                        SELECT file_name, created_at FROM document_versions WHERE project_id = :projectId
                        ORDER BY major, minor LIMIT 1
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new FirstDocument(rs.getString("file_name"),
                        rs.getObject("created_at", OffsetDateTime.class).atZoneSameInstant(KST).toLocalDate()))
                .optional();
    }

    public int countInvites(Long teamId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM team_invites WHERE team_id = :teamId")
                .param("teamId", teamId)
                .query(Integer.class)
                .single();
    }
}
