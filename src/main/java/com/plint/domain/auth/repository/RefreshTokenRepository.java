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

    // 탭 여러 개가 같은 쿠키로 동시에 재발급해도 로그인이 풀리지 않게, 바꾼 직후 잠깐은 직전 토큰을 받아 줌
    public static final Duration ROTATION_GRACE = Duration.ofSeconds(10);

    private static final String KEY = "auth:refresh:";
    private static final String PREVIOUS_KEY = "auth:refresh-prev:";

    // 저장된 토큰과 같으면 새 토큰으로 바꾸고 직전 토큰을 잠깐 기억 → 새 토큰 반환.
    // 방금 바뀐 직전 토큰이면(동시 요청) 지금 토큰을 그대로 반환. 그 외(재사용 · 로그아웃 후)는 nil
    private static final RedisScript<String> ROTATE_SCRIPT = RedisScript.of("""
            local current = redis.call('GET', KEYS[1])
            if current == ARGV[1] then
                redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
                redis.call('SET', KEYS[2], ARGV[1], 'PX', ARGV[4])
                return ARGV[2]
            end
            if current and redis.call('GET', KEYS[2]) == ARGV[1] then
                return current
            end
            return false
            """, String.class);

    // 로그인 · 메일 인증으로 새로 발급할 때 직전 토큰 기록도 지움 (옛 세션 토큰이 유예로 새 세션 토큰을 받지 못하게)
    private static final RedisScript<Long> SAVE_SCRIPT = RedisScript.of("""
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            redis.call('DEL', KEYS[2])
            return 1
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public void save(Long userId, String refreshToken, Duration ttl) {
        redisTemplate.execute(SAVE_SCRIPT, List.of(KEY + userId, PREVIOUS_KEY + userId),
                refreshToken, String.valueOf(ttl.toMillis()));
    }

    /**
     * @return 이번 요청에 내려줄 Refresh Token (새로 바꾼 토큰, 또는 동시 요청이면 방금 바뀐 토큰).
     *         쓸 수 없는 토큰이면 null
     */
    public String rotate(Long userId, String oldToken, String newToken, Duration ttl) {
        return redisTemplate.execute(ROTATE_SCRIPT, List.of(KEY + userId, PREVIOUS_KEY + userId),
                oldToken, newToken, String.valueOf(ttl.toMillis()), String.valueOf(ROTATION_GRACE.toMillis()));
    }

    public void delete(Long userId) {
        redisTemplate.delete(List.of(KEY + userId, PREVIOUS_KEY + userId));
    }
}
