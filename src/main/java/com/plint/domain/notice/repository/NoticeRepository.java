package com.plint.domain.notice.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.global.util.AdminSearch;

@Repository
@RequiredArgsConstructor
public class NoticeRepository {

    private final JdbcClient jdbcClient;

    public record Row(Long noticeId, String kind, String title, String content, OffsetDateTime createdAt,
                      OffsetDateTime updatedAt, boolean hidden, boolean read) {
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
     * 사용자 화면용. 숨긴 공지 빼고 최신순, 내가 읽었는지 함께
     */
    public List<Row> visiblePage(Long userId, int offset, int limit) {
        return jdbcClient.sql("""
                        SELECT n.notice_id, n.kind, n.title, NULL AS content, n.created_at, n.updated_at, n.hidden,
                               EXISTS (SELECT 1 FROM notice_reads r WHERE r.notice_id = n.notice_id AND r.user_id = :userId)
                                   AS read
                        FROM notices n
                        WHERE NOT n.hidden
                        ORDER BY n.created_at DESC, n.notice_id DESC
                        OFFSET :offset LIMIT :limit
                        """)
                .param("userId", userId)
                .param("offset", offset)
                .param("limit", limit)
                .query(NoticeRepository::row)
                .list();
    }

    public long countVisible() {
        return jdbcClient.sql("SELECT COUNT(*) FROM notices WHERE NOT hidden").query(Long.class).single();
    }

    /**
     * 운영자 화면용. 숨긴 공지도 포함, 최신순
     */
    // 운영 콘솔 검색: 제목 일부 · 종류 · 숨김 여부 · 올린 날짜
    private static final String ADMIN_WHERE = """
            FROM notices
            WHERE (CAST(:keyword AS TEXT) IS NULL OR title ILIKE CAST(:keyword AS TEXT) ESCAPE '\\')
              AND (CAST(:kind AS VARCHAR) IS NULL OR kind = :kind)
              AND (CAST(:hidden AS BOOLEAN) IS NULL OR hidden = :hidden)
              AND (CAST(:from AS TIMESTAMPTZ) IS NULL OR created_at >= :from)
              AND (CAST(:until AS TIMESTAMPTZ) IS NULL OR created_at < :until)
            """;

    /**
     * 숨긴 공지 포함 최신순
     *
     * @param kind   null이면 모든 종류
     * @param hidden null이면 숨김 여부 상관없이
     */
    public List<Row> allPage(AdminSearch search, String kind, Boolean hidden, int offset, int limit) {
        return jdbcClient.sql("SELECT notice_id, kind, title, NULL AS content, created_at, updated_at, hidden, "
                        + "false AS read " + ADMIN_WHERE
                        + " ORDER BY created_at DESC, notice_id DESC OFFSET :offset LIMIT :limit")
                .param("keyword", search.pattern())
                .param("kind", kind)
                .param("hidden", hidden)
                .param("from", search.from())
                .param("until", search.until())
                .param("offset", offset)
                .param("limit", limit)
                .query(NoticeRepository::row)
                .list();
    }

    public long countAll(AdminSearch search, String kind, Boolean hidden) {
        return jdbcClient.sql("SELECT COUNT(*) " + ADMIN_WHERE)
                .param("keyword", search.pattern())
                .param("kind", kind)
                .param("hidden", hidden)
                .param("from", search.from())
                .param("until", search.until())
                .query(Long.class)
                .single();
    }

    /**
     * 숨기지 않았고, 읽지 않았고, since 이후에 올린 공지 수
     */
    public int countUnreadSince(Long userId, OffsetDateTime since) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM notices n
                        WHERE NOT n.hidden
                          AND n.created_at >= :since
                          AND NOT EXISTS (SELECT 1 FROM notice_reads r WHERE r.notice_id = n.notice_id AND r.user_id = :userId)
                        """)
                .param("userId", userId)
                .param("since", since)
                .query(Integer.class)
                .single();
    }

    /**
     * 숨긴 공지도 찾음. 사용자 화면에서는 hidden을 보고 막아야 함
     */
    public Optional<Row> find(Long noticeId) {
        return jdbcClient.sql("""
                        SELECT notice_id, kind, title, content, created_at, updated_at, hidden, false AS read FROM notices
                        WHERE notice_id = :noticeId
                        """)
                .param("noticeId", noticeId)
                .query(NoticeRepository::row)
                .optional();
    }

    /**
     * 숨김 상태는 그대로 둠
     *
     * @return 고친 행 수 (없는 공지면 0)
     */
    public int update(Long noticeId, String kind, String title, String content) {
        return jdbcClient.sql("""
                        UPDATE notices SET kind = :kind, title = :title, content = :content, updated_at = now()
                        WHERE notice_id = :noticeId
                        """)
                .param("noticeId", noticeId)
                .param("kind", kind)
                .param("title", title)
                .param("content", content)
                .update();
    }

    /**
     * @return 바꾼 행 수 (없는 공지면 0)
     */
    public int updateHidden(Long noticeId, boolean hidden) {
        return jdbcClient.sql("UPDATE notices SET hidden = :hidden WHERE notice_id = :noticeId")
                .param("noticeId", noticeId)
                .param("hidden", hidden)
                .update();
    }

    /**
     * 읽음 기록은 FK ON DELETE CASCADE로 같이 지워짐
     *
     * @return 지운 행 수 (없는 공지면 0)
     */
    public int delete(Long noticeId) {
        return jdbcClient.sql("DELETE FROM notices WHERE notice_id = :noticeId")
                .param("noticeId", noticeId)
                .update();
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
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class),
                rs.getBoolean("hidden"), rs.getBoolean("read"));
    }
}
