package com.plint.domain.auth.repository;

import java.time.Duration;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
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

    // 새 코드로 바꾸면서 틀린 횟수도 0으로 (지우기 · 저장 · 만료를 한 번에)
    private static final RedisScript<Long> SAVE_SCRIPT = RedisScript.of("""
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], 'code', ARGV[1], 'failed', 0)
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return 1
            """, Long.class);

    // 동시 요청으로 횟수 제한을 넘지 못하게 확인 · 증가 · 삭제를 한 번에. 키가 없으면 새로 만들지 않음
    private static final RedisScript<Long> VERIFY_SCRIPT = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1]) == 0 then return -1 end
            if redis.call('HGET', KEYS[1], 'code') == ARGV[1] then
                redis.call('DEL', KEYS[1])
                return 0
            end
            local failed = redis.call('HINCRBY', KEYS[1], 'failed', 1)
            if failed >= tonumber(ARGV[2]) then redis.call('DEL', KEYS[1]) end
            return failed
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    /**
     * 1분 안에 다시 요청했으면 false
     */
    public boolean tryStartCooldown(String email) {
        Boolean started = redisTemplate.opsForValue().setIfAbsent(COOLDOWN_KEY + email, "1", RESEND_COOLDOWN);
        return Boolean.TRUE.equals(started);
    }

    public void save(String email, String code) {
        redisTemplate.execute(SAVE_SCRIPT, List.of(CODE_KEY + email), code, String.valueOf(CODE_TTL.toMillis()));
    }

    /**
     * @return {@link VerifyResult#MATCHED}면 코드는 지워짐. 틀린 횟수가 maxFailed에 닿아도 지워짐
     */
    public VerifyResult verify(String email, String code, int maxFailed) {
        Long result = redisTemplate.execute(VERIFY_SCRIPT, List.of(CODE_KEY + email), code, String.valueOf(maxFailed));
        if (result == null || result < 0) {
            return VerifyResult.NOT_FOUND;
        }
        return result == 0 ? VerifyResult.MATCHED : VerifyResult.MISMATCHED;
    }

    // 메일 발송에 실패하면 바로 다시 요청할 수 있게 풀어 줌
    public void deleteWithCooldown(String email) {
        redisTemplate.delete(List.of(CODE_KEY + email, COOLDOWN_KEY + email));
    }

    public enum VerifyResult {
        MATCHED,
        MISMATCHED,
        NOT_FOUND // 만료 · 이미 사용 · 틀린 횟수 초과
    }
}
