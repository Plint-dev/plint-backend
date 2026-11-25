package com.plint.domain.matching.repository;

import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 모집 공고 신고 쓰기
 */
@Repository
@RequiredArgsConstructor
public class JobPostReportRepository {

    private final JdbcClient jdbcClient;

    /**
     * 신고할 공고의 팀 · 상태
     */
    public record Target(Long teamId, String status) {
    }

    public Optional<Target> findTarget(Long postId) {
        return jdbcClient.sql("SELECT team_id, status FROM job_posts WHERE job_post_id = :postId")
                .param("postId", postId)
                .query((rs, rowNum) -> new Target(rs.getLong("team_id"), rs.getString("status")))
                .optional();
    }

    /**
     * 같은 사람이 같은 공고를 이미 신고했으면 저장하지 않고 빈 값
     */
    public Optional<Long> insert(Long postId, Long userId, String reason) {
        return jdbcClient.sql("""
                        INSERT INTO job_post_reports (job_post_id, user_id, reason, created_at)
                        VALUES (:postId, :userId, :reason, now())
                        ON CONFLICT (job_post_id, user_id) DO NOTHING
                        RETURNING job_post_report_id
                        """)
                .param("postId", postId)
                .param("userId", userId)
                .param("reason", reason)
                .query(Long.class)
                .optional();
    }
}
