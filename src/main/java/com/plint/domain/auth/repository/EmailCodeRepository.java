package com.plint.domain.auth.repository;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * 이메일 인증 코드 (Redis). 코드와 틀린 횟수를 한 해시에 두고 10분 뒤 자동 삭제
 */
@Repository
@RequiredArgsConstructor
public class EmailCodeRepository {

    public static final Duration CODE_TTL = Duration.ofMinutes(10);
    public static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);

    private static final String CODE_KEY = "auth:email-code:";
    private static final String COOLDOWN_KEY = "auth:email-cooldown:";
    private static final String FIELD_CODE = "code";
    private static final String FIELD_FAILED = "failed";

    private final StringRedisTemplate redisTemplate;

    /**
     * 1분 안에 다시 요청했으면 false
     */
    public boolean tryStartCooldown(String email) {
        Boolean started = redisTemplate.opsForValue().setIfAbsent(COOLDOWN_KEY + email, "1", RESEND_COOLDOWN);
        return Boolean.TRUE.equals(started);
    }

    public void save(String email, String code) {
        String key = CODE_KEY + email;
        redisTemplate.delete(key); // 새 코드를 받으면 틀린 횟수도 처음부터
        redisTemplate.opsForHash().putAll(key, Map.of(FIELD_CODE, code, FIELD_FAILED, "0"));
        redisTemplate.expire(key, CODE_TTL);
    }

    public Optional<String> findCode(String email) {
        Object code = redisTemplate.opsForHash().get(CODE_KEY + email, FIELD_CODE);
        return Optional.ofNullable(code).map(Object::toString);
    }

    /**
     * 틀린 횟수를 하나 올리고 올린 값을 돌려줌
     */
    public long increaseFailedCount(String email) {
        return redisTemplate.opsForHash().increment(CODE_KEY + email, FIELD_FAILED, 1);
    }

    public void delete(String email) {
        redisTemplate.delete(CODE_KEY + email);
    }

    // 메일 발송에 실패하면 바로 다시 요청할 수 있게 풀어 줌
    public void deleteWithCooldown(String email) {
        redisTemplate.delete(CODE_KEY + email);
        redisTemplate.delete(COOLDOWN_KEY + email);
    }
}
