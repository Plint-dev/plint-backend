package com.plint.domain.figma.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.global.util.KstTime;

@Repository
@RequiredArgsConstructor
public class FigmaLinkRepository {

    private static final String SELECT = """
            SELECT f.figma_link_id, f.project_id, f.url, f.name, f.kind, f.file_name, f.thumbnail_url,
                   f.thumbnail_expires_at, f.previewable, f.created_by, u.name AS created_by_name, f.created_at
            FROM figma_links f
            JOIN users u ON u.user_id = f.created_by
            """;

    private final JdbcClient jdbcClient;

    public record Link(Long figmaLinkId, Long projectId, String url, String name, String kind, String fileName,
                       String thumbnailUrl, Instant thumbnailExpiresAt, boolean previewable, Long createdBy,
                       String createdByName, OffsetDateTime createdAt) {
    }

    /**
     * 프로젝트의 링크 전부 (최근 추가한 순)
     */
    public List<Link> findByProject(Long projectId) {
        return jdbcClient.sql(SELECT + " WHERE f.project_id = :projectId ORDER BY f.created_at DESC, f.figma_link_id DESC")
                .param("projectId", projectId)
                .query((rs, rowNum) -> link(rs))
                .list();
    }

    public Optional<Link> find(Long figmaLinkId) {
        return jdbcClient.sql(SELECT + " WHERE f.figma_link_id = :id")
                .param("id", figmaLinkId)
                .query((rs, rowNum) -> link(rs))
                .optional();
    }

    public boolean existsUrl(Long projectId, String url) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM figma_links WHERE project_id = :projectId AND url = :url)")
                .param("projectId", projectId)
                .param("url", url)
                .query(Boolean.class)
                .single();
    }

    public Long insert(Long projectId, Long userId, String url, String name, String kind, String fileName,
                       String thumbnailUrl, Instant thumbnailExpiresAt, boolean previewable) {
        return jdbcClient.sql("""
                        INSERT INTO figma_links (project_id, url, name, kind, file_name, thumbnail_url,
                                                 thumbnail_expires_at, previewable, created_by, created_at)
                        VALUES (:projectId, :url, :name, :kind, :fileName, :thumbnailUrl, :expiresAt, :previewable,
                                :userId, now())
                        RETURNING figma_link_id
                        """)
                .param("projectId", projectId)
                .param("url", url)
                .param("name", name)
                .param("kind", kind)
                .param("fileName", fileName)
                .param("thumbnailUrl", thumbnailUrl)
                .param("expiresAt", timestamp(thumbnailExpiresAt))
                .param("previewable", previewable)
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    public void updateName(Long figmaLinkId, String name) {
        jdbcClient.sql("UPDATE figma_links SET name = :name WHERE figma_link_id = :id")
                .param("name", name)
                .param("id", figmaLinkId)
                .update();
    }

    /**
     * 다시 받은 미리보기. 파일 이름은 받았을 때만 바꿈 (못 받으면 예전 이름 유지)
     */
    public void updatePreview(Long figmaLinkId, String fileName, String thumbnailUrl, Instant thumbnailExpiresAt,
                              boolean previewable) {
        jdbcClient.sql("""
                        UPDATE figma_links
                        SET file_name = COALESCE(:fileName, file_name), thumbnail_url = :thumbnailUrl,
                            thumbnail_expires_at = :expiresAt, previewable = :previewable
                        WHERE figma_link_id = :id
                        """)
                .param("fileName", fileName)
                .param("thumbnailUrl", thumbnailUrl)
                .param("expiresAt", timestamp(thumbnailExpiresAt))
                .param("previewable", previewable)
                .param("id", figmaLinkId)
                .update();
    }

    public void delete(Long figmaLinkId) {
        jdbcClient.sql("DELETE FROM figma_links WHERE figma_link_id = :id")
                .param("id", figmaLinkId)
                .update();
    }

    private static Link link(ResultSet rs) throws SQLException {
        Timestamp expiresAt = rs.getTimestamp("thumbnail_expires_at");
        return new Link(rs.getLong("figma_link_id"), rs.getLong("project_id"), rs.getString("url"),
                rs.getString("name"), rs.getString("kind"), rs.getString("file_name"), rs.getString("thumbnail_url"),
                expiresAt == null ? null : expiresAt.toInstant(), rs.getBoolean("previewable"), rs.getLong("created_by"),
                rs.getString("created_by_name"), KstTime.toOffset(rs.getTimestamp("created_at").toLocalDateTime()));
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
