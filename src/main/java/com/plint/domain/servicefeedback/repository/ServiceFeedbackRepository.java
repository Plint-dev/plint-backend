package com.plint.domain.servicefeedback.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.global.util.AdminSearch;

@Repository
@RequiredArgsConstructor
public class ServiceFeedbackRepository {

    private final JdbcClient jdbcClient;

    public record Row(Long serviceFeedbackId, String kind, String content, String userName, String userEmail,
                      OffsetDateTime createdAt) {
    }

    public Long insert(Long userId, String kind, String content) {
        return jdbcClient.sql("""
                        INSERT INTO service_feedbacks (user_id, kind, content, created_at)
                        VALUES (:userId, :kind, :content, now()) RETURNING service_feedback_id
                        """)
                .param("userId", userId)
                .param("kind", kind)
                .param("content", content)
                .query(Long.class)
                .single();
    }

    public List<Row> mine(Long userId, int limit) {
        return jdbcClient.sql("""
                        SELECT f.service_feedback_id, f.kind, f.content, u.name, u.email, f.created_at
                        FROM service_feedbacks f JOIN users u ON u.user_id = f.user_id
                        WHERE f.user_id = :userId
                        ORDER BY f.created_at DESC, f.service_feedback_id DESC
                        LIMIT :limit
                        """)
                .param("userId", userId)
                .param("limit", limit)
                .query(ServiceFeedbackRepository::row)
                .list();
    }

    // 운영 콘솔 검색: 종류 · 작성자 이메일 일부 · 보낸 날짜
    private static final String ADMIN_WHERE = """
            FROM service_feedbacks f JOIN users u ON u.user_id = f.user_id
            WHERE (CAST(:kind AS VARCHAR) IS NULL OR f.kind = :kind)
              AND (CAST(:email AS TEXT) IS NULL OR u.email ILIKE CAST(:email AS TEXT) ESCAPE '\\')
              AND (CAST(:from AS TIMESTAMPTZ) IS NULL OR f.created_at >= :from)
              AND (CAST(:until AS TIMESTAMPTZ) IS NULL OR f.created_at < :until)
            """;

    /**
     * @param kind   null이면 모든 종류
     * @param search 작성자 이메일 일부 · 보낸 날짜
     * @param latest true 최신순 · false 오래된순
     */
    public List<Row> allPage(String kind, AdminSearch search, boolean latest, int offset, int limit) {
        String order = latest ? "f.created_at DESC, f.service_feedback_id DESC"
                : "f.created_at ASC, f.service_feedback_id ASC";
        return jdbcClient.sql("SELECT f.service_feedback_id, f.kind, f.content, u.name, u.email, f.created_at "
                        + ADMIN_WHERE + " ORDER BY " + order + " OFFSET :offset LIMIT :limit")
                .param("kind", kind)
                .param("email", search.pattern())
                .param("from", search.from())
                .param("until", search.until())
                .param("offset", offset)
                .param("limit", limit)
                .query(ServiceFeedbackRepository::row)
                .list();
    }

    public long count(String kind, AdminSearch search) {
        return jdbcClient.sql("SELECT COUNT(*) " + ADMIN_WHERE)
                .param("kind", kind)
                .param("email", search.pattern())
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

    private static Row row(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new Row(rs.getLong("service_feedback_id"), rs.getString("kind"), rs.getString("content"),
                rs.getString("name"), rs.getString("email"), rs.getObject("created_at", OffsetDateTime.class));
    }
}
