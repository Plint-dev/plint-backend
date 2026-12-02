package com.plint.domain.auth.repository;

import java.time.Duration;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import com.plint.domain.auth.dto.EmailCodePurpose;

/**
 * 이메일 인증 코드 (Redis). 코드와 틀린 횟수를 한 해시에 두고 10분 뒤 자동 삭제.
 * 가입용 코드로 비밀번호를 추가 · 재설정하지 못하게 용도마다 키를 나눔 (재전송 1분 제한은 함께 씀)
 */
@Repository
@RequiredArgsConstructor
public class EmailCodeRepository {

    public static final Duration CODE_TTL = Duration.ofMinutes(10);
    public static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);

    private static final String CODE_KEY = "auth:email-code:";
    private static final String ADD_PASSWORD_CODE_KEY = "auth:add-password-code:";
    private static final String RESET_PASSWORD_CODE_KEY = "auth:reset-password-code:";
    private static final String COOLDOWN_KEY = "auth:email-cooldown:";

    // 새 코드로 바꾸면서 틀린 횟수도 0으로 (지우기 · 저장 · 만료를 한 번에)
    private static final RedisScript<Long> SAVE_SCRIPT = RedisScript.of("""
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], 'code', ARGV[1], 'failed', 0)
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return 1
            """, Long.class);

    // 맞는지 확인만 하고 지우지 않음. 틀리면 횟수 증가 · 초과 시 삭제를 한 번에 (동시 요청으로 제한을 넘지 못하게)
    // 키가 없으면 새로 만들지 않음
    private static final RedisScript<Long> CHECK_SCRIPT = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1]) == 0 then return -1 end
            if redis.call('HGET', KEYS[1], 'code') == ARGV[1] then return 0 end
            local failed = redis.call('HINCRBY', KEYS[1], 'failed', 1)
            if failed >= tonumber(ARGV[2]) then redis.call('DEL', KEYS[1]) end
            return failed
            """, Long.class);

    // 코드가 그대로일 때만 지움. 동시 요청 중 하나만 1을 받음
    private static final RedisScript<Long> CONSUME_SCRIPT = RedisScript.of("""
            if redis.call('HGET', KEYS[1], 'code') == ARGV[1] then
                redis.call('DEL', KEYS[1])
                return 1
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    /**
     * 1분 안에 다시 요청했으면 false
     */
    public boolean tryStartCooldown(String email) {
        Boolean started = redisTemplate.opsForValue().setIfAbsent(COOLDOWN_KEY + email, "1", RESEND_COOLDOWN);
        return Boolean.TRUE.equals(started);
    }

    public void save(EmailCodePurpose purpose, String email, String code) {
        redisTemplate.execute(SAVE_SCRIPT, List.of(codeKey(purpose, email)), code, String.valueOf(CODE_TTL.toMillis()));
    }

    /**
     * 맞아도 지우지 않음 (다른 확인을 마친 뒤 {@link #consume}). 틀린 횟수가 maxFailed에 닿으면 지워짐
     */
    public CheckResult check(EmailCodePurpose purpose, String email, String code, int maxFailed) {
        Long result = redisTemplate.execute(CHECK_SCRIPT, List.of(codeKey(purpose, email)), code, String.valueOf(maxFailed));
        if (result == null || result < 0) {
            return CheckResult.NOT_FOUND;
        }
        return result == 0 ? CheckResult.MATCHED : CheckResult.MISMATCHED;
    }

    /**
     * @return 이 요청이 코드를 지웠으면 true (한 코드는 한 번만 쓰임)
     */
    public boolean consume(EmailCodePurpose purpose, String email, String code) {
        Long result = redisTemplate.execute(CONSUME_SCRIPT, List.of(codeKey(purpose, email)), code);
        return result != null && result == 1;
    }

    // 메일 발송에 실패하면 바로 다시 요청할 수 있게 풀어 줌
    public void deleteWithCooldown(EmailCodePurpose purpose, String email) {
        redisTemplate.delete(List.of(codeKey(purpose, email), COOLDOWN_KEY + email));
    }

    private String codeKey(EmailCodePurpose purpose, String email) {
        String prefix = switch (purpose) {
            case SIGNUP -> CODE_KEY;
            case ADD_PASSWORD -> ADD_PASSWORD_CODE_KEY;
            case RESET_PASSWORD -> RESET_PASSWORD_CODE_KEY;
        };
        return prefix + email;
    }

    public enum CheckResult {
        MATCHED,
        MISMATCHED,
        NOT_FOUND // 만료 · 이미 사용 · 틀린 횟수 초과
    }
}
