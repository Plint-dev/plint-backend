package com.plint.domain.invite.repository;

import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * 승인 요청 다시 보내기 제한 (Redis). 초대 하나당 1시간에 한 번
 */
@Repository
@RequiredArgsConstructor
public class InviteRemindRepository {

    public static final Duration COOLDOWN = Duration.ofHours(1);

    private static final String KEY = "invite:remind:";

    private final StringRedisTemplate redisTemplate;

    /**
     * 1시간 안에 이미 보냈으면 false
     */
    public boolean tryStart(Long inviteId) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(KEY + inviteId, "1", COOLDOWN));
    }
}
