package com.plint.domain.auth.repository;

import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * 회원별 마지막으로 발급한 Refresh Token (Redis). 재발급 · 로그아웃(#9)에서 비교 · 삭제
 */
@Repository
@RequiredArgsConstructor
public class RefreshTokenRepository {

    private static final String KEY = "auth:refresh:";

    private final StringRedisTemplate redisTemplate;

    public void save(Long userId, String refreshToken, Duration ttl) {
        redisTemplate.opsForValue().set(KEY + userId, refreshToken, ttl);
    }
}
