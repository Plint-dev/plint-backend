package com.plint.domain.issue.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.issue.entity.IssueType;
import com.plint.domain.issue.service.AssigneeRule.Member;
import com.plint.global.auth.Job;

/**
 * 이슈 만들기. 번호(issue_no)는 프로젝트 안에서 이어지므로 프로젝트를 잠그고 매김
 */
@Repository
@RequiredArgsConstructor
public class IssueWriteRepository {

    private final JdbcClient jdbcClient;

    /**
     * @param requesterId 올린 사람 (AI 이슈는 null)
     * @param quote       원문에서 고른 문장 (없으면 null)
     */
    public record NewIssue(Long projectId, String title, String description, String summary, String source,
                           IssueType type, String detectType, String severity, Long assigneeId,
                           Long detectedVersionId, List<Long> requirementIds, Long requesterId,
                           LocalDate deadline, Long feedbackId, Quote quote) {

        /**
         * AI가 찾은 충돌 이슈
         */
        public static NewIssue ai(Long projectId, String title, String reason, String summary, IssueType type,
                                  String detectType, String severity, Long assigneeId, Long versionId,
                                  List<Long> requirementIds) {
            return new NewIssue(projectId, title, reason, summary, "AI", type, detectType, severity, assigneeId,
                    versionId, requirementIds, null, null, null, null);
        }
    }

    /**
     * 원문에서 고른 문장 (위치는 그 버전 원문 기준)
     */
    public record Quote(int start, int end, String text, String proposedText) {
    }

    /**
     * 담당자 후보: 프로젝트 팀의 활성 멤버와 그 팀에서 맡은 미결 이슈 수
     */
    public List<Member> members(Long projectId) {
        return jdbcClient.sql("""
                        SELECT tm.user_id, tm.is_admin, tm.is_owner, tm.joined_at,
                               ARRAY(SELECT job FROM team_member_jobs j WHERE j.team_member_id = tm.team_member_id) AS jobs,
                               (SELECT COUNT(*) FROM issues i JOIN projects ip ON ip.project_id = i.project_id
                                WHERE ip.team_id = tm.team_id AND i.assignee_id = tm.user_id
                                  AND i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')) AS open_issues
                        FROM team_members tm JOIN projects p ON p.team_id = tm.team_id
                        WHERE p.project_id = :projectId AND tm.status = 'ACTIVE'
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> {
                    Timestamp joinedAt = rs.getTimestamp("joined_at");
                    return new Member(rs.getLong("user_id"), rs.getBoolean("is_admin"), rs.getBoolean("is_owner"),
                            jobs(rs.getArray("jobs")), rs.getInt("open_issues"),
                            joinedAt == null ? null : joinedAt.toLocalDateTime());
                })
                .list();
    }

    /**
     * 담당자를 정하기 전에 불러, 동시에 이슈를 만들 때 번호 · 미결 이슈 수가 엇갈리지 않게
     */
    public void lockProject(Long projectId) {
        jdbcClient.sql("SELECT project_id FROM projects WHERE project_id = :projectId FOR UPDATE")
                .param("projectId", projectId)
                .query(Long.class)
                .single();
    }

    /**
     * 프로젝트를 잠근 트랜잭션 안에서 부를 것
     *
     * @return 만든 이슈 id
     */
    public Long insert(NewIssue issue) {
        int issueNo = jdbcClient.sql("SELECT COALESCE(MAX(issue_no), 0) + 1 FROM issues WHERE project_id = :projectId")
                .param("projectId", issue.projectId())
                .query(Integer.class)
                .single();
        Long issueId = jdbcClient.sql("""
                        INSERT INTO issues (project_id, issue_no, title, description, summary, source, issue_type,
                                            detect_type, severity, status, assignee_id, requester_id, deadline,
                                            detected_version_id, feedback_id, quote_start, quote_end, quote_text,
                                            quote_proposed_text, created_at, updated_at)
                        VALUES (:projectId, :issueNo, :title, :description, :summary, :source, :type,
                                :detectType, :severity, 'DISCUSSION', :assigneeId, :requesterId, :deadline,
                                :versionId, :feedbackId, :quoteStart, :quoteEnd, :quoteText, :quoteProposed, now(), now())
                        RETURNING issue_id
                        """)
                .param("projectId", issue.projectId())
                .param("issueNo", issueNo)
                .param("title", issue.title())
                .param("description", issue.description())
                .param("summary", issue.summary())
                .param("source", issue.source())
                .param("type", issue.type().name())
                .param("detectType", issue.detectType())
                .param("severity", issue.severity())
                .param("assigneeId", issue.assigneeId())
                .param("versionId", issue.detectedVersionId())
                .param("requesterId", issue.requesterId())
                .param("deadline", issue.deadline())
                .param("feedbackId", issue.feedbackId())
                .param("quoteStart", issue.quote() == null ? null : issue.quote().start())
                .param("quoteEnd", issue.quote() == null ? null : issue.quote().end())
                .param("quoteText", issue.quote() == null ? null : issue.quote().text())
                .param("quoteProposed", issue.quote() == null ? null : issue.quote().proposedText())
                .query(Long.class)
                .single();
        for (Long requirementId : issue.requirementIds()) {
            jdbcClient.sql("""
                            INSERT INTO issue_requirements (issue_id, requirement_id) VALUES (:issueId, :requirementId)
                            ON CONFLICT DO NOTHING
                            """)
                    .param("issueId", issueId)
                    .param("requirementId", requirementId)
                    .update();
        }
        return issueId;
    }

    private static Set<Job> jobs(Array array) throws SQLException {
        Set<Job> jobs = EnumSet.noneOf(Job.class);
        if (array != null) {
            for (Object job : (Object[]) array.getArray()) {
                jobs.add(Job.valueOf((String) job));
            }
        }
        return jobs;
    }
}
