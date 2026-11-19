package com.plint.domain.project.repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 홈 대시보드 통계용 날짜별 이슈 수. 날짜는 한국 시간 기준
 */
@Repository
@RequiredArgsConstructor
public class HomeStatsRepository {

    // 결정 · 반영 · 닫힘으로 끝난 시각 (결정 없이 닫혔으면 마지막으로 바뀐 시각)
    private static final String RESOLVED_AT = """
            CASE WHEN i.status IN ('DISCUSSION', 'REQUESTING', 'HELD') THEN NULL
                 ELSE COALESCE((SELECT MAX(d.decided_at) FROM decisions d WHERE d.issue_id = i.issue_id), i.updated_at)
            END""";

    private final JdbcClient jdbcClient;

    /**
     * 팀 전체 프로젝트(숨기거나 삭제한 프로젝트 제외)에서 [from, to) 사이에 생긴 이슈 수 (날짜별)
     */
    public Map<LocalDate, Integer> createdByTeam(Long teamId, OffsetDateTime from, OffsetDateTime to) {
        return countByDay("""
                SELECT (i.created_at AT TIME ZONE 'Asia/Seoul')::date AS day, COUNT(*) AS n
                FROM issues i JOIN projects p ON p.project_id = i.project_id
                WHERE p.team_id = :id AND p.hidden_at IS NULL AND p.deleted_at IS NULL
                  AND i.created_at >= :from AND i.created_at < :to
                GROUP BY 1
                """, teamId, from, to);
    }

    public Map<LocalDate, Integer> createdByProject(Long projectId, OffsetDateTime from, OffsetDateTime to) {
        return countByDay("""
                SELECT (i.created_at AT TIME ZONE 'Asia/Seoul')::date AS day, COUNT(*) AS n
                FROM issues i
                WHERE i.project_id = :id AND i.created_at >= :from AND i.created_at < :to
                GROUP BY 1
                """, projectId, from, to);
    }

    public Map<LocalDate, Integer> resolvedByProject(Long projectId, OffsetDateTime from, OffsetDateTime to) {
        return countByDay("""
                SELECT (r.resolved_at AT TIME ZONE 'Asia/Seoul')::date AS day, COUNT(*) AS n
                FROM (SELECT %s AS resolved_at FROM issues i WHERE i.project_id = :id) r
                WHERE r.resolved_at >= :from AND r.resolved_at < :to
                GROUP BY 1
                """.formatted(RESOLVED_AT), projectId, from, to);
    }

    public int countOpen(Long projectId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM issues
                        WHERE project_id = :projectId AND status IN ('DISCUSSION', 'REQUESTING', 'HELD')
                        """)
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    private Map<LocalDate, Integer> countByDay(String sql, Long id, OffsetDateTime from, OffsetDateTime to) {
        Map<LocalDate, Integer> counts = new HashMap<>();
        jdbcClient.sql(sql)
                .param("id", id)
                .param("from", from)
                .param("to", to)
                .query((rs, rowNum) -> counts.put(rs.getObject("day", LocalDate.class), rs.getInt("n")))
                .list();
        return counts;
    }
}
