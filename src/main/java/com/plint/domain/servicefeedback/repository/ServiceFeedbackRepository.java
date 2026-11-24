package com.plint.domain.servicefeedback.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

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

    public List<Row> allPage(int offset, int limit) {
        return jdbcClient.sql("""
                        SELECT f.service_feedback_id, f.kind, f.content, u.name, u.email, f.created_at
                        FROM service_feedbacks f JOIN users u ON u.user_id = f.user_id
                        ORDER BY f.created_at DESC, f.service_feedback_id DESC
                        OFFSET :offset LIMIT :limit
                        """)
                .param("offset", offset)
                .param("limit", limit)
                .query(ServiceFeedbackRepository::row)
                .list();
    }

    public long countAll() {
        return jdbcClient.sql("SELECT COUNT(*) FROM service_feedbacks").query(Long.class).single();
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
