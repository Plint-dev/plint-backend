package com.plint.domain.team.repository;

import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 팀 해체: 진행 중인 초대 취소 · 모집 공고 마감 · 팀 soft delete
 */
@Repository
@RequiredArgsConstructor
public class TeamDisbandRepository {

    private final JdbcClient jdbcClient;

    /**
     * 같은 팀을 두 번 해체하지 않게 잠그고 이름을 읽음 (이미 해체했으면 빈 값)
     */
    public Optional<String> lockName(Long teamId) {
        return jdbcClient.sql("SELECT name FROM teams WHERE team_id = :teamId AND deleted_at IS NULL FOR UPDATE")
                .param("teamId", teamId)
                .query(String.class)
                .optional();
    }

    public List<Long> activeMemberUserIds(Long teamId) {
        return jdbcClient.sql("SELECT user_id FROM team_members WHERE team_id = :teamId AND status = 'ACTIVE'")
                .param("teamId", teamId)
                .query(Long.class)
                .list();
    }

    public void cancelOpenInvites(Long teamId) {
        jdbcClient.sql("UPDATE team_invites SET status = 'CANCELED' WHERE team_id = :teamId AND status = 'SENT'")
                .param("teamId", teamId)
                .update();
    }

    /**
     * @return 이번에 마감한 공고 id
     */
    public List<Long> closeJobPosts(Long teamId) {
        return jdbcClient.sql("""
                        UPDATE job_posts SET status = 'CLOSED'
                        WHERE team_id = :teamId AND status <> 'CLOSED'
                        RETURNING job_post_id
                        """)
                .param("teamId", teamId)
                .query(Long.class)
                .list();
    }

    public void markDeleted(Long teamId) {
        jdbcClient.sql("UPDATE teams SET deleted_at = now() WHERE team_id = :teamId")
                .param("teamId", teamId)
                .update();
    }
}
