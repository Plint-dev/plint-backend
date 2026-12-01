package com.plint.domain.matching.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.global.util.AdminSearch;

/**
 * 모집 공고 신고 쓰기 · 운영자용 목록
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

    /**
     * 운영자용 신고 한 건
     */
    public record AdminRow(Long reportId, Long postId, String postTitle, String teamName, String postStatus,
                           int reportCount, String reason, String reporterEmail, OffsetDateTime createdAt) {
    }

    // 운영 콘솔 검색: 공고 제목 · 팀 이름 · 신고자 이메일 일부, 공고 상태, 신고 날짜
    private static final String ADMIN_FROM = """
            FROM job_post_reports r
            JOIN job_posts p ON p.job_post_id = r.job_post_id
            JOIN teams t ON t.team_id = p.team_id
            JOIN users u ON u.user_id = r.user_id
            WHERE (CAST(:keyword AS TEXT) IS NULL
                   OR p.title ILIKE CAST(:keyword AS TEXT) ESCAPE '\\'
                   OR t.name ILIKE CAST(:keyword AS TEXT) ESCAPE '\\'
                   OR u.email ILIKE CAST(:keyword AS TEXT) ESCAPE '\\')
              AND (CAST(:status AS VARCHAR) IS NULL OR p.status = :status)
              AND (CAST(:from AS TIMESTAMPTZ) IS NULL OR r.created_at >= :from)
              AND (CAST(:until AS TIMESTAMPTZ) IS NULL OR r.created_at < :until)
            """;

    /**
     * @param status       null이면 모든 상태
     * @param mostReported true면 그 공고의 신고 수가 많은 순(같으면 최신순), false면 최신순
     */
    public List<AdminRow> adminPage(AdminSearch search, String status, boolean mostReported, int offset,
                                    int limit) {
        String order = mostReported
                ? "report_count DESC, r.created_at DESC, r.job_post_report_id DESC"
                : "r.created_at DESC, r.job_post_report_id DESC";
        return jdbcClient.sql("""
                        SELECT r.job_post_report_id, r.job_post_id, p.title, t.name AS team_name, p.status,
                               (SELECT COUNT(*) FROM job_post_reports x WHERE x.job_post_id = r.job_post_id)
                                   AS report_count,
                               r.reason, u.email, r.created_at
                        """ + ADMIN_FROM + " ORDER BY " + order + " OFFSET :offset LIMIT :limit")
                .param("keyword", search.pattern())
                .param("status", status)
                .param("from", search.from())
                .param("until", search.until())
                .param("offset", offset)
                .param("limit", limit)
                .query((rs, rowNum) -> new AdminRow(rs.getLong("job_post_report_id"), rs.getLong("job_post_id"),
                        rs.getString("title"), rs.getString("team_name"), rs.getString("status"),
                        rs.getInt("report_count"), rs.getString("reason"), rs.getString("email"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    public long count(AdminSearch search, String status) {
        return jdbcClient.sql("SELECT COUNT(*) " + ADMIN_FROM)
                .param("keyword", search.pattern())
                .param("status", status)
                .param("from", search.from())
                .param("until", search.until())
                .query(Long.class)
                .single();
    }

    public Optional<String> email(Long userId) {
        return jdbcClient.sql("SELECT email FROM users WHERE user_id = :userId")
                .param("userId", userId)
                .query(String.class)
                .optional();
    }
}
