package com.plint.domain.notification.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 알림 저장 · 내 알림 목록 · 읽음. 메일 묶음 발송은 따로 추가
 */
@Repository
@RequiredArgsConstructor
public class NotificationRepository {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    /**
     * @param type DB notifications.type 값 (예: INVITE_EXPIRED)
     */
    /**
     * 해체한 팀 · 숨기거나 삭제한 프로젝트(payload의 projectId)의 알림은 저장하지 않음
     */
    public void save(Long userId, Long teamId, String type, Map<String, Object> payload) {
        jdbcClient.sql("""
                        INSERT INTO notifications (user_id, team_id, type, payload, created_at)
                        SELECT :userId, :teamId, :type, CAST(:payload AS jsonb), now()
                        WHERE NOT EXISTS (SELECT 1 FROM teams t WHERE t.team_id = :teamId AND t.deleted_at IS NOT NULL)
                          AND NOT EXISTS (
                              SELECT 1 FROM projects p
                              WHERE p.project_id = (CAST(:payload AS jsonb) ->> 'projectId')::bigint
                                AND (p.hidden_at IS NOT NULL OR p.deleted_at IS NOT NULL))
                        """)
                .param("userId", userId)
                .param("teamId", teamId)
                .param("type", type)
                .param("payload", objectMapper.writeValueAsString(payload))
                .update();
    }

    public record Row(Long notificationId, Long teamId, String type, Map<String, Object> payload, boolean read,
                      OffsetDateTime createdAt) {
    }

    /**
     * 최신순
     */
    public List<Row> mine(Long userId, boolean unreadOnly, int offset, int limit) {
        return jdbcClient.sql("""
                        SELECT notification_id, team_id, type, payload::text AS payload, read_at IS NOT NULL AS read,
                               created_at
                        FROM notifications
                        WHERE user_id = :userId AND (NOT :unreadOnly OR read_at IS NULL)
                        ORDER BY created_at DESC, notification_id DESC
                        OFFSET :offset LIMIT :limit
                        """)
                .param("userId", userId)
                .param("unreadOnly", unreadOnly)
                .param("offset", offset)
                .param("limit", limit)
                .query((rs, rowNum) -> new Row(rs.getLong("notification_id"), (Long) rs.getObject("team_id"),
                        rs.getString("type"), payload(rs.getString("payload")), rs.getBoolean("read"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    /**
     * 이 프로젝트의 안 읽은 알림 중 types만, 최신순
     */
    public List<Row> unreadInProject(Long userId, Long projectId, List<String> types, int limit) {
        return jdbcClient.sql("""
                        SELECT notification_id, team_id, type, payload::text AS payload, false AS read, created_at
                        FROM notifications
                        WHERE user_id = :userId AND read_at IS NULL AND type IN (:types)
                          AND payload ->> 'projectId' = :projectId
                        ORDER BY created_at DESC, notification_id DESC
                        LIMIT :limit
                        """)
                .param("userId", userId)
                .param("projectId", String.valueOf(projectId))
                .param("types", types)
                .param("limit", limit)
                .query((rs, rowNum) -> new Row(rs.getLong("notification_id"), (Long) rs.getObject("team_id"),
                        rs.getString("type"), payload(rs.getString("payload")), false,
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    public long countUnreadInProject(Long userId, Long projectId, List<String> types) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM notifications
                        WHERE user_id = :userId AND read_at IS NULL AND type IN (:types)
                          AND payload ->> 'projectId' = :projectId
                        """)
                .param("userId", userId)
                .param("projectId", String.valueOf(projectId))
                .param("types", types)
                .query(Long.class)
                .single();
    }

    public long count(Long userId, boolean unreadOnly) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM notifications
                        WHERE user_id = :userId AND (NOT :unreadOnly OR read_at IS NULL)
                        """)
                .param("userId", userId)
                .param("unreadOnly", unreadOnly)
                .query(Long.class)
                .single();
    }

    /**
     * 내 알림만 읽음 처리 (이미 읽은 건 그대로)
     *
     * @param ids 비어 있으면 전부
     */
    public void markRead(Long userId, List<Long> ids) {
        if (ids.isEmpty()) {
            jdbcClient.sql("UPDATE notifications SET read_at = now() WHERE user_id = :userId AND read_at IS NULL")
                    .param("userId", userId)
                    .update();
            return;
        }
        jdbcClient.sql("""
                        UPDATE notifications SET read_at = now()
                        WHERE user_id = :userId AND read_at IS NULL AND notification_id IN (:ids)
                        """)
                .param("userId", userId)
                .param("ids", ids)
                .update();
    }

    /**
     * 팀 id → 이름. 없는(삭제된) 팀은 빠짐
     */
    public Map<Long, String> teamNames(Collection<Long> teamIds) {
        return names("SELECT team_id AS id, name FROM teams WHERE team_id IN (:ids)", teamIds);
    }

    /**
     * 프로젝트 id → 이름. 없는(삭제된) 프로젝트는 빠짐
     */
    public Map<Long, String> projectNames(Collection<Long> projectIds) {
        return names("SELECT project_id AS id, name FROM projects WHERE project_id IN (:ids)", projectIds);
    }

    private Map<Long, String> names(String sql, Collection<Long> ids) {
        Map<Long, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        jdbcClient.sql(sql)
                .param("ids", ids)
                .query((rs, rowNum) -> names.put(rs.getLong("id"), rs.getString("name")))
                .list();
        return names;
    }

    private Map<String, Object> payload(String json) {
        return json == null ? new LinkedHashMap<>()
                : objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
                });
    }
}
