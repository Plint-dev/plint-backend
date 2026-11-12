package com.plint.domain.invite.repository;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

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

    /**
     * 다시 보낼 수 있을 때까지 남은 시간 (키 TTL). 이미 만료됐으면 empty
     */
    public Optional<Duration> remaining(Long inviteId) {
        Long millis = redisTemplate.getExpire(KEY + inviteId, TimeUnit.MILLISECONDS);
        if (millis == null || millis <= 0) {
            return Optional.empty();
        }
        return Optional.of(Duration.ofMillis(millis));
    }
}
