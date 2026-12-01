package com.plint.domain.notification.service;

import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.global.security.PlintOperator;

/**
 * Plint 운영자 계정에 보내는 알림 (새 사용자 피드백 · 새 공고 신고). 운영자 계정이 없으면 보내지 않음
 */
@Component
@RequiredArgsConstructor
public class OperatorNotifier {

    static final String NEW_FEEDBACK = "OPERATOR_NEW_FEEDBACK";
    static final String NEW_REPORT = "OPERATOR_NEW_REPORT";

    private final JdbcClient jdbcClient;
    private final NotificationRepository notificationRepository;

    /**
     * @param kind INCONVENIENT / BUG / SUGGESTION / ETC
     */
    public void newFeedback(Long feedbackId, String kind) {
        send(NEW_FEEDBACK, Map.of("serviceFeedbackId", feedbackId, "kind", kind));
    }

    /**
     * 공고 팀 이름과 지금까지 그 공고에 들어온 신고 수를 함께 담음
     */
    public void newReport(Long postId) {
        jdbcClient.sql("""
                        SELECT t.name, (SELECT COUNT(*) FROM job_post_reports r WHERE r.job_post_id = p.job_post_id)
                        FROM job_posts p JOIN teams t ON t.team_id = p.team_id
                        WHERE p.job_post_id = :postId
                        """)
                .param("postId", postId)
                .query((rs, rowNum) -> Map.<String, Object>of("postId", postId, "teamName", rs.getString(1),
                        "reportCount", rs.getLong(2)))
                .optional()
                .ifPresent(payload -> send(NEW_REPORT, payload));
    }

    private void send(String type, Map<String, Object> payload) {
        jdbcClient.sql("SELECT user_id FROM users WHERE LOWER(email) = :email")
                .param("email", PlintOperator.EMAIL)
                .query(Long.class)
                .optional()
                .ifPresent(operatorId -> notificationRepository.save(operatorId, null, type, payload));
    }
}
