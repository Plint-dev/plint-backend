package com.plint.domain.user.repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 회원의 소속 팀 조회. 팀 엔티티(#11)가 생기기 전이라 SQL로 직접 조회
 */
@Repository
@RequiredArgsConstructor
public class UserTeamQueryRepository {

    private final JdbcClient jdbcClient;

    /**
     * 내보내진(REMOVED) 팀 · 해체한 팀은 빼고, 오래 소속된 순
     */
    public List<TeamMembershipRow> findMemberships(Long userId) {
        return jdbcClient.sql("""
                        SELECT t.team_id, t.name AS team_name, tm.team_member_id, tm.status,
                               tm.is_admin, tm.is_owner, tm.fields,
                               ARRAY(SELECT j.job FROM team_member_jobs j
                                     WHERE j.team_member_id = tm.team_member_id ORDER BY j.job) AS jobs
                        FROM team_members tm
                        JOIN teams t ON t.team_id = tm.team_id AND t.deleted_at IS NULL
                        WHERE tm.user_id = :userId AND tm.status <> 'REMOVED'
                        ORDER BY tm.created_at, tm.team_member_id
                        """)
                .param("userId", userId)
                .query((rs, rowNum) -> new TeamMembershipRow(
                        rs.getLong("team_id"),
                        rs.getString("team_name"),
                        rs.getLong("team_member_id"),
                        rs.getString("status"),
                        rs.getBoolean("is_admin"),
                        rs.getBoolean("is_owner"),
                        textArray(rs, "jobs"),
                        textArray(rs, "fields")))
                .list();
    }

    /**
     * 팀에서 가장 최근에 만든 프로젝트 (숨기거나 삭제한 프로젝트 제외)
     */
    public Optional<Long> findLatestProjectId(Long teamId) {
        return jdbcClient.sql("""
                        SELECT project_id FROM projects
                        WHERE team_id = :teamId AND hidden_at IS NULL AND deleted_at IS NULL
                        ORDER BY created_at DESC, project_id DESC
                        LIMIT 1
                        """)
                .param("teamId", teamId)
                .query(Long.class)
                .optional();
    }

    public int countUnreadNotifications(Long userId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM notifications WHERE user_id = :userId AND read_at IS NULL")
                .param("userId", userId)
                .query(Integer.class)
                .single();
    }

    private static List<String> textArray(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    public record TeamMembershipRow(
            Long teamId,
            String teamName,
            Long memberId,
            String status,
            boolean isAdmin,
            boolean isOwner,
            List<String> jobs,
            List<String> fields
    ) {
    }
}
