package com.plint.domain.issue.repository;

import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 이슈 목록 (ISS-01) · 상세 (ISS-03) 조회
 */
@Repository
@RequiredArgsConstructor
public class IssueQueryRepository {

    static final String OPEN_STATUSES = "('DISCUSSION', 'REQUESTING', 'HELD')";

    private final JdbcClient jdbcClient;

    /**
     * @param requestedToMe 나에게 의견을 요청했고 아직 답하지 않음
     */
    public record Row(Long issueId, int issueNo, String title, String issueType, String detectType, String severity,
                      String status, String source, LocalDate deadline, Long assigneeId, String assigneeName,
                      Long requesterId, String requesterName, List<Long> requirementIds, List<Integer> reqNos,
                      boolean requestedToMe) {
    }

    public record Detail(Long issueId, Long projectId, Long teamId, int issueNo, String title, String description,
                         String summary, String issueType, String detectType, String severity, String status,
                         String source, LocalDate deadline, Long assigneeId, String assigneeName, Long requesterId,
                         String requesterName, Integer quoteStart, Integer quoteEnd, String quoteText,
                         String quoteProposedText, Long detectedVersionId, String closeReason) {
    }

    public record LinkedRequirement(Long requirementId, int reqNo, String text) {
    }

    /**
     * 의견 요청을 받은 사람마다 한 줄 (답하지 않았으면 body · answeredAt 없음)
     */
    public record Opinion(Long opinionId, Long opinionRequestId, Long userId, String name, List<String> jobs,
                          String body, LocalDateTime answeredAt, LocalDateTime editedAt, String requestContent,
                          LocalDate requestDeadline, String requestedByName, LocalDateTime requestedAt) {
    }

    /**
     * @param appliedVersion 수정안을 반영한 작은 버전 (v2.1). 반영 안 했으면 null
     * @param optionLabel    고른 참고 선택지 (A · B). 안 골랐으면 null
     */
    public record Decision(Long decisionId, String result, String reason, LocalDateTime decidedAt,
                           String decidedByName, String appliedVersion, String optionLabel, String optionTitle) {
    }

    public record DecisionChange(int reqNo, String beforeText, String afterText) {
    }

    public List<Row> rows(Long projectId, Long userId) {
        return jdbcClient.sql("""
                        SELECT i.issue_id, i.issue_no, i.title, i.issue_type, i.detect_type, i.severity, i.status,
                               i.source, i.deadline, i.assignee_id, au.name AS assignee_name,
                               i.requester_id, ru.name AS requester_name,
                               ARRAY(SELECT ir.requirement_id FROM issue_requirements ir
                                     WHERE ir.issue_id = i.issue_id ORDER BY ir.requirement_id) AS requirement_ids,
                               ARRAY(SELECT r.req_no FROM issue_requirements ir
                                     JOIN requirements r ON r.requirement_id = ir.requirement_id
                                     WHERE ir.issue_id = i.issue_id ORDER BY r.req_no) AS req_nos,
                               EXISTS (SELECT 1 FROM opinion_requests req
                                       JOIN opinions o ON o.opinion_request_id = req.opinion_request_id
                                       WHERE req.issue_id = i.issue_id AND o.user_id = :userId
                                         AND o.answered_at IS NULL) AS requested_to_me
                        FROM issues i
                        LEFT JOIN users au ON au.user_id = i.assignee_id
                        LEFT JOIN users ru ON ru.user_id = i.requester_id
                        WHERE i.project_id = :projectId
                        """)
                .param("projectId", projectId)
                .param("userId", userId)
                .query((rs, rowNum) -> new Row(rs.getLong("issue_id"), rs.getInt("issue_no"), rs.getString("title"),
                        rs.getString("issue_type"), rs.getString("detect_type"), rs.getString("severity"),
                        rs.getString("status"), rs.getString("source"), date(rs, "deadline"),
                        (Long) rs.getObject("assignee_id"), rs.getString("assignee_name"),
                        (Long) rs.getObject("requester_id"), rs.getString("requester_name"),
                        longs(rs.getArray("requirement_ids")), ints(rs.getArray("req_nos")),
                        rs.getBoolean("requested_to_me")))
                .list();
    }

    public Optional<Detail> detail(Long issueId) {
        return jdbcClient.sql("""
                        SELECT i.issue_id, i.project_id, p.team_id, i.issue_no, i.title, i.description, i.summary,
                               i.issue_type, i.detect_type, i.severity, i.status, i.source, i.deadline,
                               i.assignee_id, au.name AS assignee_name, i.requester_id, ru.name AS requester_name,
                               i.quote_start, i.quote_end, i.quote_text, i.quote_proposed_text, i.detected_version_id,
                               i.close_reason
                        FROM issues i JOIN projects p ON p.project_id = i.project_id
                        LEFT JOIN users au ON au.user_id = i.assignee_id
                        LEFT JOIN users ru ON ru.user_id = i.requester_id
                        WHERE i.issue_id = :issueId
                        """)
                .param("issueId", issueId)
                .query((rs, rowNum) -> new Detail(rs.getLong("issue_id"), rs.getLong("project_id"), rs.getLong("team_id"),
                        rs.getInt("issue_no"), rs.getString("title"), rs.getString("description"),
                        rs.getString("summary"), rs.getString("issue_type"), rs.getString("detect_type"),
                        rs.getString("severity"), rs.getString("status"), rs.getString("source"), date(rs, "deadline"),
                        (Long) rs.getObject("assignee_id"), rs.getString("assignee_name"),
                        (Long) rs.getObject("requester_id"), rs.getString("requester_name"),
                        (Integer) rs.getObject("quote_start"), (Integer) rs.getObject("quote_end"),
                        rs.getString("quote_text"), rs.getString("quote_proposed_text"),
                        (Long) rs.getObject("detected_version_id"), rs.getString("close_reason")))
                .optional();
    }

    /**
     * 걸린 요구사항과 가장 최근 문장
     */
    public List<LinkedRequirement> requirements(Long issueId) {
        return jdbcClient.sql("""
                        SELECT r.requirement_id, r.req_no,
                               (SELECT rr.text FROM requirement_revisions rr
                                JOIN document_versions v ON v.document_version_id = rr.document_version_id
                                WHERE rr.requirement_id = r.requirement_id AND v.status = 'READY'
                                ORDER BY v.major DESC, v.minor DESC LIMIT 1) AS text
                        FROM issue_requirements ir JOIN requirements r ON r.requirement_id = ir.requirement_id
                        WHERE ir.issue_id = :issueId ORDER BY r.req_no
                        """)
                .param("issueId", issueId)
                .query((rs, rowNum) -> new LinkedRequirement(rs.getLong("requirement_id"), rs.getInt("req_no"),
                        rs.getString("text")))
                .list();
    }

    public List<Opinion> opinions(Long issueId, Long teamId) {
        return jdbcClient.sql("""
                        SELECT o.opinion_id, o.opinion_request_id, o.user_id, u.name, o.body, o.answered_at, o.edited_at,
                               req.content, req.deadline, req.created_at AS requested_at, rb.name AS requested_by_name,
                               ARRAY(SELECT j.job FROM team_members tm JOIN team_member_jobs j
                                     ON j.team_member_id = tm.team_member_id
                                     WHERE tm.team_id = :teamId AND tm.user_id = o.user_id ORDER BY j.job) AS jobs
                        FROM opinion_requests req
                        JOIN opinions o ON o.opinion_request_id = req.opinion_request_id
                        JOIN users u ON u.user_id = o.user_id
                        JOIN users rb ON rb.user_id = req.requested_by
                        WHERE req.issue_id = :issueId
                        ORDER BY o.answered_at NULLS LAST, o.opinion_id
                        """)
                .param("issueId", issueId)
                .param("teamId", teamId)
                .query((rs, rowNum) -> {
                    Timestamp answeredAt = rs.getTimestamp("answered_at");
                    Timestamp editedAt = rs.getTimestamp("edited_at");
                    return new Opinion(rs.getLong("opinion_id"), rs.getLong("opinion_request_id"), rs.getLong("user_id"),
                            rs.getString("name"), strings(rs.getArray("jobs")), rs.getString("body"),
                            answeredAt == null ? null : answeredAt.toLocalDateTime(),
                            editedAt == null ? null : editedAt.toLocalDateTime(), rs.getString("content"),
                            date(rs, "deadline"), rs.getString("requested_by_name"),
                            rs.getTimestamp("requested_at").toLocalDateTime());
                })
                .list();
    }

    public Optional<Decision> decision(Long issueId) {
        return jdbcClient.sql("""
                        SELECT d.decision_id, d.result, d.reason, d.decided_at, u.name, v.major, v.minor,
                               o.order_no, o.title AS option_title
                        FROM decisions d JOIN users u ON u.user_id = d.decided_by
                        LEFT JOIN document_versions v ON v.document_version_id = d.applied_version_id
                        LEFT JOIN issue_options o ON o.issue_option_id = d.issue_option_id
                        WHERE d.issue_id = :issueId
                        """)
                .param("issueId", issueId)
                .query((rs, rowNum) -> {
                    int major = rs.getInt("major");
                    String version = rs.wasNull() ? null
                            : rs.getInt("minor") == 0 ? "v" + major : "v" + major + "." + rs.getInt("minor");
                    int orderNo = rs.getInt("order_no");
                    String optionLabel = rs.wasNull() ? null : String.valueOf((char) ('A' + orderNo - 1));
                    return new Decision(rs.getLong("decision_id"), rs.getString("result"), rs.getString("reason"),
                            rs.getTimestamp("decided_at").toLocalDateTime(), rs.getString("name"), version,
                            optionLabel, rs.getString("option_title"));
                })
                .optional();
    }

    // 결정 때 바꾼 문장 (요구사항 번호순)
    public List<DecisionChange> decisionChanges(Long decisionId) {
        return jdbcClient.sql("""
                        SELECT r.req_no, dc.before_text, dc.after_text
                        FROM decision_changes dc JOIN requirements r ON r.requirement_id = dc.requirement_id
                        WHERE dc.decision_id = :decisionId ORDER BY r.req_no
                        """)
                .param("decisionId", decisionId)
                .query((rs, rowNum) -> new DecisionChange(rs.getInt("req_no"), rs.getString("before_text"),
                        rs.getString("after_text")))
                .list();
    }

    /**
     * 이 이슈가 결정되기를 기다리는 태스크 (걸린 요구사항의 할 일 · 진행 중 태스크). T-08, T-08-1
     */
    public List<String> blockedTasks(Long issueId) {
        return jdbcClient.sql("""
                        SELECT t.task_no, t.sub_no FROM tasks t
                        WHERE t.requirement_id IN (SELECT requirement_id FROM issue_requirements WHERE issue_id = :issueId)
                          AND t.status IN ('TODO', 'IN_PROGRESS')
                        ORDER BY t.task_no, t.sub_no NULLS FIRST
                        """)
                .param("issueId", issueId)
                .query((rs, rowNum) -> {
                    Integer sub = (Integer) rs.getObject("sub_no");
                    String label = "T-%02d".formatted(rs.getInt("task_no"));
                    return sub == null ? label : label + "-" + sub;
                })
                .list();
    }

    /**
     * 요구사항마다 진행 중인 이슈 번호 (직접 올리기 중복 막기용)
     */
    public Optional<Integer> openIssueOn(List<Long> requirementIds) {
        if (requirementIds.isEmpty()) {
            return Optional.empty();
        }
        return jdbcClient.sql("""
                        SELECT i.issue_no FROM issues i JOIN issue_requirements ir ON ir.issue_id = i.issue_id
                        WHERE ir.requirement_id IN (:ids) AND i.status IN %s ORDER BY i.issue_no LIMIT 1
                        """.formatted(OPEN_STATUSES))
                .param("ids", requirementIds)
                .query(Integer.class)
                .list().stream().findFirst();
    }

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        Date date = rs.getDate(column);
        return date == null ? null : date.toLocalDate();
    }

    private static List<Long> longs(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.stream((Object[]) array.getArray()).map(v -> ((Number) v).longValue()).toList();
    }

    private static List<Integer> ints(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.stream((Object[]) array.getArray()).map(v -> ((Number) v).intValue()).toList();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
    }
}
