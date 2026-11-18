package com.plint.domain.notice.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class NoticeRepository {

    private final JdbcClient jdbcClient;

    public record Row(Long noticeId, String kind, String title, String content, OffsetDateTime createdAt,
                      boolean read) {
    }

    public Long insert(String kind, String title, String content, Long createdBy) {
        return jdbcClient.sql("""
                        INSERT INTO notices (kind, title, content, created_by, created_at)
                        VALUES (:kind, :title, :content, :createdBy, now()) RETURNING notice_id
                        """)
                .param("kind", kind)
                .param("title", title)
                .param("content", content)
                .param("createdBy", createdBy)
                .query(Long.class)
                .single();
    }

    /**
     * 최신순, 내가 읽었는지 함께
     */
    public List<Row> page(Long userId, int offset, int limit) {
        return jdbcClient.sql("""
                        SELECT n.notice_id, n.kind, n.title, NULL AS content, n.created_at,
                               EXISTS (SELECT 1 FROM notice_reads r WHERE r.notice_id = n.notice_id AND r.user_id = :userId)
                                   AS read
                        FROM notices n
                        ORDER BY n.created_at DESC, n.notice_id DESC
                        OFFSET :offset LIMIT :limit
                        """)
                .param("userId", userId)
                .param("offset", offset)
                .param("limit", limit)
                .query(NoticeRepository::row)
                .list();
    }

    public long count() {
        return jdbcClient.sql("SELECT COUNT(*) FROM notices").query(Long.class).single();
    }

    /**
     * 읽지 않았고 since 이후에 올린 공지 수
     */
    public int countUnreadSince(Long userId, OffsetDateTime since) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM notices n
                        WHERE n.created_at >= :since
                          AND NOT EXISTS (SELECT 1 FROM notice_reads r WHERE r.notice_id = n.notice_id AND r.user_id = :userId)
                        """)
                .param("userId", userId)
                .param("since", since)
                .query(Integer.class)
                .single();
    }

    public Optional<Row> find(Long noticeId) {
        return jdbcClient.sql("""
                        SELECT notice_id, kind, title, content, created_at, false AS read FROM notices
                        WHERE notice_id = :noticeId
                        """)
                .param("noticeId", noticeId)
                .query(NoticeRepository::row)
                .optional();
    }

    public void markRead(Long noticeId, Long userId) {
        jdbcClient.sql("""
                        INSERT INTO notice_reads (notice_id, user_id, read_at) VALUES (:noticeId, :userId, now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("noticeId", noticeId)
                .param("userId", userId)
                .update();
    }

    public Optional<String> email(Long userId) {
        return jdbcClient.sql("SELECT email FROM users WHERE user_id = :userId")
                .param("userId", userId)
                .query(String.class)
                .optional();
    }

    private static Row row(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new Row(rs.getLong("notice_id"), rs.getString("kind"), rs.getString("title"), rs.getString("content"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getBoolean("read"));
    }
}
