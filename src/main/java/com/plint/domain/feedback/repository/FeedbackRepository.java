package com.plint.domain.feedback.repository;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 피드백 · 주제 · 수집 설정
 */
@Repository
@RequiredArgsConstructor
public class FeedbackRepository {

    public static final int MAX_CLASSIFY_ATTEMPTS = 3;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SLUG_CHARS = "abcdefghijkmnpqrstuvwxyz23456789";
    private static final int SLUG_LENGTH = 10;

    private final JdbcClient jdbcClient;

    public record Settings(Long projectId, String formSlug, boolean formReceiving, boolean autoCollect,
                           String appStoreId, String playStoreId, LocalDateTime lastCollectedAt) {
    }

    public record Item(Long feedbackId, String content, String category, String source, String topic,
                       LocalDateTime writtenAt, Integer issueNo) {
    }

    public record Topic(Long topicId, String name, int count, int last24h, int previous7d) {
    }

    public record Unclassified(Long feedbackId, String content) {
    }

    // ---- 설정

    /**
     * 프로젝트 설정 (없으면 공개 폼 링크와 함께 만듦)
     */
    public Settings settings(Long projectId) {
        jdbcClient.sql("""
                        INSERT INTO feedback_settings (project_id, form_slug) VALUES (:projectId, :slug)
                        ON CONFLICT (project_id) DO NOTHING
                        """)
                .param("projectId", projectId)
                .param("slug", newSlug())
                .update();
        return find(projectId).orElseThrow();
    }

    public Optional<Settings> find(Long projectId) {
        return jdbcClient.sql("SELECT * FROM feedback_settings WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query((rs, rowNum) -> settings(rs))
                .optional();
    }

    public Optional<Settings> findBySlug(String slug) {
        return jdbcClient.sql("SELECT * FROM feedback_settings WHERE form_slug = :slug")
                .param("slug", slug)
                .query((rs, rowNum) -> settings(rs))
                .optional();
    }

    /**
     * 앱스토어 앱을 바꾸면 마지막 수집 시각을 비워 새 앱의 리뷰를 처음부터 모음
     */
    public void updateSettings(Long projectId, boolean formReceiving, boolean autoCollect, String appStoreId,
                               String playStoreId) {
        jdbcClient.sql("""
                        UPDATE feedback_settings SET form_receiving = :formReceiving, auto_collect = :autoCollect,
                                                     app_store_id = :appStoreId, play_store_id = :playStoreId,
                                                     last_collected_at = CASE WHEN app_store_id IS DISTINCT FROM :appStoreId
                                                                              THEN NULL ELSE last_collected_at END
                        WHERE project_id = :projectId
                        """)
                .param("formReceiving", formReceiving)
                .param("autoCollect", autoCollect)
                .param("appStoreId", appStoreId)
                .param("playStoreId", playStoreId)
                .param("projectId", projectId)
                .update();
    }

    /**
     * 자동 수집 대상 (켜져 있고 앱스토어 앱을 고른 프로젝트)
     */
    public List<Settings> autoCollectTargets() {
        // 숨기거나 삭제한 프로젝트는 수집하지 않음
        return jdbcClient.sql("""
                        SELECT s.* FROM feedback_settings s
                        JOIN projects p ON p.project_id = s.project_id AND p.hidden_at IS NULL AND p.deleted_at IS NULL
                        WHERE s.auto_collect AND s.app_store_id IS NOT NULL
                        """)
                .query((rs, rowNum) -> settings(rs))
                .list();
    }

    public void markCollected(Long projectId) {
        jdbcClient.sql("UPDATE feedback_settings SET last_collected_at = now() WHERE project_id = :projectId")
                .param("projectId", projectId)
                .update();
    }

    // ---- 피드백

    /**
     * @return 새로 저장했으면 true (같은 리뷰가 이미 있으면 false)
     */
    public boolean insert(Long projectId, String source, String externalId, String content, OffsetDateTime writtenAt) {
        return jdbcClient.sql("""
                        INSERT INTO feedbacks (project_id, source, external_id, content, written_at)
                        VALUES (:projectId, :source, :externalId, :content, :writtenAt)
                        ON CONFLICT (project_id, source, external_id) DO NOTHING
                        """)
                .param("projectId", projectId)
                .param("source", source)
                .param("externalId", externalId)
                .param("content", content)
                .param("writtenAt", writtenAt)
                .update() > 0;
    }

    /**
     * 스팸을 뺀 피드백 (최근 순). 조건이 null이면 거르지 않음
     */
    public List<Item> list(Long projectId, Long topicId, List<String> categories, List<String> sources) {
        return jdbcClient.sql("""
                        SELECT f.feedback_id, f.content, f.category, f.source, t.name AS topic, f.written_at,
                               (SELECT i.issue_no FROM issues i WHERE i.feedback_id = f.feedback_id
                                ORDER BY i.issue_id DESC LIMIT 1) AS issue_no
                        FROM feedbacks f LEFT JOIN feedback_topics t ON t.feedback_topic_id = f.feedback_topic_id
                        WHERE f.project_id = :projectId AND NOT f.is_spam
                          AND (CAST(:topicId AS BIGINT) IS NULL OR f.feedback_topic_id = :topicId)
                          AND (:allCategories OR f.category = ANY(:categories))
                          AND (:allSources OR f.source = ANY(:sources))
                        ORDER BY f.written_at DESC, f.feedback_id DESC
                        """)
                .param("projectId", projectId)
                .param("topicId", topicId)
                .param("allCategories", categories.isEmpty())
                .param("categories", categories.toArray(String[]::new))
                .param("allSources", sources.isEmpty())
                .param("sources", sources.toArray(String[]::new))
                .query((rs, rowNum) -> new Item(rs.getLong("feedback_id"), rs.getString("content"),
                        rs.getString("category"), rs.getString("source"), rs.getString("topic"),
                        rs.getTimestamp("written_at").toLocalDateTime(), (Integer) rs.getObject("issue_no")))
                .list();
    }

    /**
     * 주제별 건수 (스팸 제외). 최근 24시간 · 그 전 7일 건수도 (급증 계산용)
     */
    public List<Topic> topics(Long projectId) {
        return jdbcClient.sql("""
                        SELECT t.feedback_topic_id, t.name,
                               COUNT(f.feedback_id) AS count,
                               COUNT(f.feedback_id) FILTER (WHERE f.written_at > now() - interval '24 hours') AS last24h,
                               COUNT(f.feedback_id) FILTER (WHERE f.written_at <= now() - interval '24 hours'
                                                              AND f.written_at > now() - interval '8 days') AS previous7d
                        FROM feedback_topics t
                        LEFT JOIN feedbacks f ON f.feedback_topic_id = t.feedback_topic_id AND NOT f.is_spam
                        WHERE t.project_id = :projectId
                        GROUP BY t.feedback_topic_id, t.name
                        HAVING COUNT(f.feedback_id) > 0
                        ORDER BY count DESC, t.feedback_topic_id
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new Topic(rs.getLong("feedback_topic_id"), rs.getString("name"),
                        rs.getInt("count"), rs.getInt("last24h"), rs.getInt("previous7d")))
                .list();
    }

    public boolean topicInProject(Long topicId, Long projectId) {
        return !jdbcClient.sql("SELECT 1 FROM feedback_topics WHERE feedback_topic_id = :id AND project_id = :projectId")
                .param("id", topicId)
                .param("projectId", projectId)
                .query(Integer.class)
                .list().isEmpty();
    }

    public int spamCount(Long projectId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM feedbacks WHERE project_id = :projectId AND is_spam")
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    // ---- AI 분류

    /**
     * 아직 분류하지 않은 피드백이 있는 프로젝트
     */
    public List<Long> projectsWithUnclassified() {
        return jdbcClient.sql("""
                        SELECT DISTINCT project_id FROM feedbacks
                        WHERE category IS NULL AND NOT is_spam AND classify_attempts < :maxAttempts ORDER BY project_id
                        """)
                .param("maxAttempts", MAX_CLASSIFY_ATTEMPTS)
                .query(Long.class)
                .list();
    }

    /**
     * AI에 보낸 피드백의 시도 횟수를 늘림 (MAX_CLASSIFY_ATTEMPTS번 넘게 답이 틀리면 더 묻지 않고 미분류로 둠)
     */
    public void countClassifyAttempt(List<Long> feedbackIds) {
        if (feedbackIds.isEmpty()) {
            return;
        }
        jdbcClient.sql("UPDATE feedbacks SET classify_attempts = classify_attempts + 1 WHERE feedback_id IN (:ids)")
                .param("ids", feedbackIds)
                .update();
    }

    public List<Unclassified> unclassified(Long projectId, int limit) {
        return jdbcClient.sql("""
                        SELECT feedback_id, content FROM feedbacks
                        WHERE project_id = :projectId AND category IS NULL AND NOT is_spam
                          AND classify_attempts < :maxAttempts
                        ORDER BY written_at, feedback_id LIMIT :limit
                        """)
                .param("projectId", projectId)
                .param("maxAttempts", MAX_CLASSIFY_ATTEMPTS)
                .param("limit", limit)
                .query((rs, rowNum) -> new Unclassified(rs.getLong("feedback_id"), rs.getString("content")))
                .list();
    }

    public List<String> topicNames(Long projectId) {
        return jdbcClient.sql("SELECT name FROM feedback_topics WHERE project_id = :projectId ORDER BY feedback_topic_id")
                .param("projectId", projectId)
                .query(String.class)
                .list();
    }

    /**
     * 같은 이름의 주제가 있으면 그 주제, 없으면 새로 만듦
     */
    public Long topicId(Long projectId, String name) {
        return jdbcClient.sql("SELECT feedback_topic_id FROM feedback_topics WHERE project_id = :projectId AND name = :name")
                .param("projectId", projectId)
                .param("name", name)
                .query(Long.class)
                .optional()
                .orElseGet(() -> jdbcClient.sql("""
                                INSERT INTO feedback_topics (project_id, name) VALUES (:projectId, :name)
                                RETURNING feedback_topic_id
                                """)
                        .param("projectId", projectId)
                        .param("name", name)
                        .query(Long.class)
                        .single());
    }

    public void classify(Long feedbackId, String category, Long topicId) {
        jdbcClient.sql("UPDATE feedbacks SET category = :category, feedback_topic_id = :topicId WHERE feedback_id = :id")
                .param("category", category)
                .param("topicId", topicId)
                .param("id", feedbackId)
                .update();
    }

    public void markSpam(Long feedbackId) {
        jdbcClient.sql("UPDATE feedbacks SET is_spam = true WHERE feedback_id = :id")
                .param("id", feedbackId)
                .update();
    }

    private static Settings settings(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp collected = rs.getTimestamp("last_collected_at");
        return new Settings(rs.getLong("project_id"), rs.getString("form_slug"), rs.getBoolean("form_receiving"),
                rs.getBoolean("auto_collect"), rs.getString("app_store_id"), rs.getString("play_store_id"),
                collected == null ? null : collected.toLocalDateTime());
    }

    private static String newSlug() {
        StringBuilder slug = new StringBuilder(SLUG_LENGTH);
        for (int i = 0; i < SLUG_LENGTH; i++) {
            slug.append(SLUG_CHARS.charAt(RANDOM.nextInt(SLUG_CHARS.length())));
        }
        return slug.toString();
    }
}
