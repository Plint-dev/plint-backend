package com.plint.domain.project.repository;

import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.project.dto.HomeResponse.ChangeNotice;
import com.plint.domain.project.dto.HomeResponse.Recruiting;
import com.plint.domain.project.dto.ProjectSummaryResponse;

/**
 * 프로젝트 목록 · 홈에 필요한 여러 테이블 조회 (기획서 · 알림 · 모집 엔티티가 생기기 전이라 SQL로 조회)
 */
@Repository
@RequiredArgsConstructor
public class ProjectQueryRepository {

    private final JdbcClient jdbcClient;

    /**
     * 최근에 만든 순. 최신 버전은 v{major}, 작은 버전이 있으면 v{major}.{minor}
     */
    public List<ProjectSummaryResponse> findProjects(Long teamId) {
        return jdbcClient.sql("""
                        SELECT p.project_id, p.name, v.major, v.minor
                        FROM projects p
                        LEFT JOIN LATERAL (
                            SELECT dv.major, dv.minor FROM document_versions dv
                            WHERE dv.project_id = p.project_id
                            ORDER BY dv.major DESC, dv.minor DESC
                            LIMIT 1
                        ) v ON true
                        WHERE p.team_id = :teamId
                        ORDER BY p.created_at DESC, p.project_id DESC
                        """)
                .param("teamId", teamId)
                .query((rs, rowNum) -> {
                    Integer major = rs.getObject("major", Integer.class);
                    int minor = rs.getInt("minor");
                    String version = major == null ? null : (minor == 0 ? "v" + major : "v" + major + "." + minor);
                    return new ProjectSummaryResponse(rs.getLong("project_id"), rs.getString("name"), version);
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
                        rs.getInt("open_posts"), rs.getInt("new_applicants"), rs.getInt("interviews_today")))
                .optional()
                .filter(recruiting -> recruiting.openPosts() > 0);
    }
}
