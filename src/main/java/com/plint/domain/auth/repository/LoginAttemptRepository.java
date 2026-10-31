package com.plint.domain.auth.repository;

import java.time.Duration;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 이메일별 로그인 실패 횟수 (Redis). 첫 실패부터 10분 동안 세고, 그 안에 5번 틀리면 잠금
 */
@Repository
@RequiredArgsConstructor
public class LoginAttemptRepository {

    public static final Duration LOCK_WINDOW = Duration.ofMinutes(10);
    public static final int MAX_FAILED = 5;

    private static final String KEY = "auth:login-fail:";

    // 횟수 증가와 만료 설정을 한 번에 (첫 실패일 때만 10분 타이머 시작)
    private static final RedisScript<Long> INCREASE_SCRIPT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public boolean isLocked(String email) {
        String count = redisTemplate.opsForValue().get(KEY + email);
        return count != null && Long.parseLong(count) >= MAX_FAILED;
    }

    public void increaseFailed(String email) {
        redisTemplate.execute(INCREASE_SCRIPT, List.of(KEY + email), String.valueOf(LOCK_WINDOW.toMillis()));
    }

    public void reset(String email) {
        redisTemplate.delete(KEY + email);
    }
}
