package com.plint.domain.team.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 팀을 떠난 멤버가 맡던 일의 담당자 비우기. 끝난 이슈 · 태스크는 기록으로 남김
 */
@Repository
@RequiredArgsConstructor
public class MemberAssignmentRepository {

    private final JdbcClient jdbcClient;

    /**
     * @return 담당자를 비운 결정 전 이슈 수 (논의 중 · 의견 요청 중 · 보류)
     */
    public int unassignOpenIssues(Long teamId, Long userId) {
        return jdbcClient.sql("""
                        UPDATE issues i SET assignee_id = NULL, updated_at = now()
                        FROM projects p
                        WHERE i.project_id = p.project_id AND p.team_id = :teamId AND i.assignee_id = :userId
                          AND i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')
                        """)
                .param("teamId", teamId)
                .param("userId", userId)
                .update();
    }

    /**
     * @return 담당자를 비운 진행 전 · 진행 중 태스크 수
     */
    public int unassignOpenTasks(Long teamId, Long userId) {
        return jdbcClient.sql("""
                        UPDATE tasks t SET assignee_id = NULL, updated_at = now()
                        FROM projects p
                        WHERE t.project_id = p.project_id AND p.team_id = :teamId AND t.assignee_id = :userId
                          AND t.status IN ('TODO', 'IN_PROGRESS')
                        """)
                .param("teamId", teamId)
                .param("userId", userId)
                .update();
    }
}
