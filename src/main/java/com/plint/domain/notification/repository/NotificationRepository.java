package com.plint.domain.notification.repository;

import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * 알림 저장. 알림 목록 · 읽음 · 메일 묶음 발송은 알림 기능에서 추가
 */
@Repository
@RequiredArgsConstructor
public class NotificationRepository {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    /**
     * @param type DB notifications.type 값 (예: INVITE_EXPIRED)
     */
    public void save(Long userId, Long teamId, String type, Map<String, Object> payload) {
        jdbcClient.sql("""
                        INSERT INTO notifications (user_id, team_id, type, payload, created_at)
                        VALUES (:userId, :teamId, :type, CAST(:payload AS jsonb), now())
                        """)
                .param("userId", userId)
                .param("teamId", teamId)
                .param("type", type)
                .param("payload", objectMapper.writeValueAsString(payload))
                .update();
    }
}
