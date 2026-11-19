package com.plint.global.auth;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 팀 권한 확인 (권한 = 관리자 여부 × 직무, 단위는 팀). 서비스마다 조건을 따로 조합하지 않고 여기 메서드만 사용.
 * 내보낸(REMOVED) 멤버 · 해체한 팀의 멤버는 멤버가 아닌 것으로 봄
 */
@Component
@RequiredArgsConstructor
public class TeamPermission {

    private final JdbcClient jdbcClient;

    public TeamMembership requireMember(Long userId, Long teamId) {
        return jdbcClient.sql("""
                        SELECT tm.team_member_id, tm.is_admin, tm.is_owner,
                               ARRAY(SELECT j.job FROM team_member_jobs j
                                     WHERE j.team_member_id = tm.team_member_id) AS jobs
                        FROM team_members tm
                        JOIN teams t ON t.team_id = tm.team_id AND t.deleted_at IS NULL
                        WHERE tm.team_id = :teamId AND tm.user_id = :userId AND tm.status = 'ACTIVE'
                        """)
                .param("teamId", teamId)
                .param("userId", userId)
                .query((rs, rowNum) -> new TeamMembership(teamId, rs.getLong("team_member_id"),
                        rs.getBoolean("is_admin"), rs.getBoolean("is_owner"), toJobs(rs.getArray("jobs"))))
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_403_NOT_MEMBER));
    }

    /**
     * 프로젝트 API용. 프로젝트가 속한 팀의 멤버인지 확인. 삭제한 프로젝트는 404,
     * 숨긴 프로젝트는 읽기(GET)만 되고 바꾸는 요청은 409 (숨김 해제 전까지)
     */
    public TeamMembership requireProjectMember(Long userId, Long projectId) {
        ProjectState project = projectState(projectId);
        if (project.hidden() && isChangeRequest()) {
            throw new BusinessException(ErrorCode.PROJECT_409_HIDDEN);
        }
        return requireMember(userId, project.teamId());
    }

    /**
     * 숨김 · 숨김 해제 · 삭제처럼 숨긴 프로젝트에도 해야 하는 관리용. 삭제한 프로젝트만 404
     */
    public ProjectState projectState(Long projectId) {
        return jdbcClient.sql("""
                        SELECT team_id, hidden_at IS NOT NULL AS hidden, name
                        FROM projects WHERE project_id = :projectId AND deleted_at IS NULL
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new ProjectState(rs.getLong("team_id"), rs.getBoolean("hidden"),
                        rs.getString("name")))
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.PROJECT_404_NOT_FOUND));
    }

    public record ProjectState(Long teamId, boolean hidden, String name) {
    }

    // 요청 밖(스케줄러 · 비동기 작업)은 막지 않음
    private static boolean isChangeRequest() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return false;
        }
        String method = attributes.getRequest().getMethod();
        return !(HttpMethod.GET.matches(method) || HttpMethod.HEAD.matches(method)
                || HttpMethod.OPTIONS.matches(method));
    }

    public TeamMembership requireAdmin(Long userId, Long teamId) {
        return checkAdmin(requireMember(userId, teamId));
    }

    public TeamMembership requireOwner(Long userId, Long teamId) {
        TeamMembership membership = requireMember(userId, teamId);
        if (!membership.isOwner()) {
            throw forbidden("대표 관리자만 할 수 있습니다.");
        }
        return membership;
    }

    /**
     * 직무 중 하나라도 있으면 통과 (예: 요구사항 메뉴 = PLANNER)
     */
    public TeamMembership requireAnyJob(Long userId, Long teamId, Job... jobs) {
        return checkAnyJob(requireMember(userId, teamId), jobs);
    }

    /**
     * 관리자이면서 직무도 맞아야 통과 (예: 원문 수정 · 요구사항 걸린 이슈 결정 = 관리자 + PLANNER)
     */
    public TeamMembership requireAdminWithAnyJob(Long userId, Long teamId, Job... jobs) {
        return checkAnyJob(checkAdmin(requireMember(userId, teamId)), jobs);
    }

    private TeamMembership checkAdmin(TeamMembership membership) {
        if (!membership.isAdmin()) {
            throw forbidden("관리자만 할 수 있습니다.");
        }
        return membership;
    }

    private TeamMembership checkAnyJob(TeamMembership membership, Job... jobs) {
        if (Arrays.stream(jobs).noneMatch(membership::hasJob)) {
            throw forbidden("이 직무로는 할 수 없습니다.");
        }
        return membership;
    }

    private static BusinessException forbidden(String message) {
        return new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, message);
    }

    private static Set<Job> toJobs(Array array) throws SQLException {
        EnumSet<Job> jobs = EnumSet.noneOf(Job.class);
        if (array != null) {
            for (String job : (String[]) array.getArray()) {
                jobs.add(Job.valueOf(job));
            }
        }
        return jobs;
    }
}
