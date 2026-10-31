package com.plint.domain.auth.repository;

import java.time.Duration;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 회원별 마지막으로 발급한 Refresh Token (Redis). 회원당 하나만 유효 (재발급하면 이전 것은 무효)
 */
@Repository
@RequiredArgsConstructor
public class RefreshTokenRepository {

    private static final String KEY = "auth:refresh:";

    // 저장된 토큰이 보낸 토큰과 같을 때만 새 토큰으로 바꿈. 동시에 같은 토큰으로 재발급하면 하나만 성공
    private static final RedisScript<Long> ROTATE_SCRIPT = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
                return 1
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public void save(Long userId, String refreshToken, Duration ttl) {
        redisTemplate.opsForValue().set(KEY + userId, refreshToken, ttl);
    }

    /**
     * @return 바꿨으면 true. 저장된 토큰과 다르면(이미 쓰였거나 로그아웃) false
     */
    public boolean rotate(Long userId, String oldToken, String newToken, Duration ttl) {
        Long result = redisTemplate.execute(ROTATE_SCRIPT, List.of(KEY + userId),
                oldToken, newToken, String.valueOf(ttl.toMillis()));
        return result != null && result == 1;
    }

    public void delete(Long userId) {
        redisTemplate.delete(KEY + userId);
    }
}
