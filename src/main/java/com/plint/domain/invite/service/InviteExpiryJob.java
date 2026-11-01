package com.plint.domain.invite.service;

import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notification.repository.NotificationRepository;

/**
 * 3일이 지난 초대를 만료로 바꾸고 대표 관리자에게 알림 (1시간마다).
 * 조회 · 수락은 배치를 기다리지 않고 시각으로 바로 만료를 판단함
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InviteExpiryJob {

    private static final String INVITE_EXPIRED = "INVITE_EXPIRED";

    private final JdbcClient jdbcClient;
    private final NotificationRepository notificationRepository;

    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @Transactional
    public void expire() {
        // UPDATE … RETURNING이라 서버가 여러 대여도 한 초대는 한 번만 바뀌고 알림도 한 번만 감
        List<ExpiredInvite> expired = jdbcClient.sql("""
                        UPDATE team_invites i SET status = 'EXPIRED'
                        FROM team_members owner
                        WHERE i.status = 'SENT' AND i.expires_at <= now()
                          AND owner.team_id = i.team_id AND owner.is_owner
                        RETURNING i.team_invite_id, i.team_id, i.email, owner.user_id AS owner_id
                        """)
                .query((rs, rowNum) -> new ExpiredInvite(rs.getLong("team_invite_id"), rs.getLong("team_id"),
                        rs.getString("email"), rs.getLong("owner_id")))
                .list();
        for (ExpiredInvite invite : expired) {
            notificationRepository.save(invite.ownerId(), invite.teamId(), INVITE_EXPIRED,
                    Map.of("inviteId", invite.inviteId(), "email", invite.email() == null ? "" : invite.email()));
        }
        if (!expired.isEmpty()) {
            log.info("초대 {}건 만료 처리", expired.size());
        }
    }

    private record ExpiredInvite(Long inviteId, Long teamId, String email, Long ownerId) {
    }
}
