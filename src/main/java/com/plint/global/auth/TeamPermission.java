package com.plint.global.auth;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 팀 권한 확인 (권한 = 관리자 여부 × 직무, 단위는 팀). 서비스마다 조건을 따로 조합하지 않고 여기 메서드만 사용.
 * 승인 대기(PENDING_APPROVAL) · 내보낸(REMOVED) 멤버는 멤버가 아닌 것으로 봄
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
     * 프로젝트 API용. 프로젝트가 속한 팀의 멤버인지 확인
     */
    public TeamMembership requireProjectMember(Long userId, Long projectId) {
        Long teamId = jdbcClient.sql("SELECT team_id FROM projects WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.PROJECT_404_NOT_FOUND));
        return requireMember(userId, teamId);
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
