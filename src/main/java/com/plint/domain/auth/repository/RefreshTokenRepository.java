package com.plint.domain.auth.repository;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * 로그인한 기기(세션)별로 마지막에 발급한 Refresh Token (Redis). 세션마다 하나만 유효 (재발급하면 그 세션의 이전 것은 무효)
 * <p>
 * auth:refresh:{userId}:{sessionId} 지금 토큰 · auth:refresh-prev:{userId}:{sessionId} 직전 토큰(유예) ·
 * auth:sessions:{userId} 세션별 기기 정보 (hash)
 */
@Repository
@RequiredArgsConstructor
public class RefreshTokenRepository {

    // 탭 여러 개가 같은 쿠키로 동시에 재발급해도 로그인이 풀리지 않게, 바꾼 직후 잠깐은 직전 토큰을 받아 줌
    public static final Duration ROTATION_GRACE = Duration.ofSeconds(10);

    private static final String KEY = "auth:refresh:";
    private static final String PREVIOUS_KEY = "auth:refresh-prev:";
    private static final String SESSIONS_KEY = "auth:sessions:";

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

    // 새로 발급할 때 직전 토큰 기록도 지움
    private static final RedisScript<Long> SAVE_SCRIPT = RedisScript.of("""
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            redis.call('DEL', KEYS[2])
            return 1
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * @param device 브라우저 · OS 요약 (예: "Chrome · macOS")
     */
    public record Session(String sessionId, String device, String ip, Instant createdAt, Instant lastUsedAt) {
    }

    private record SessionInfo(String device, String ip, Instant createdAt, Instant lastUsedAt) {
    }

    public void save(Long userId, String sessionId, String refreshToken, Duration ttl, String device, String ip) {
        redisTemplate.execute(SAVE_SCRIPT, List.of(tokenKey(userId, sessionId), previousKey(userId, sessionId)),
                refreshToken, String.valueOf(ttl.toMillis()));
        Instant now = Instant.now();
        writeInfo(userId, sessionId, new SessionInfo(device, ip, now, now), ttl);
    }

    /**
     * @return 이번 요청에 내려줄 Refresh Token (새로 바꾼 토큰, 또는 동시 요청이면 방금 바뀐 토큰).
     *         쓸 수 없는 토큰이면 null
     */
    public String rotate(Long userId, String sessionId, String oldToken, String newToken, Duration ttl) {
        String issued = redisTemplate.execute(ROTATE_SCRIPT,
                List.of(tokenKey(userId, sessionId), previousKey(userId, sessionId)),
                oldToken, newToken, String.valueOf(ttl.toMillis()), String.valueOf(ROTATION_GRACE.toMillis()));
        if (issued != null) {
            SessionInfo info = readInfo(userId, sessionId);
            if (info != null) {
                writeInfo(userId, sessionId, new SessionInfo(info.device(), info.ip(), info.createdAt(), Instant.now()),
                        ttl);
            }
        }
        return issued;
    }

    /**
     * 토큰이 아직 살아 있는 세션만, 최근에 쓴 순 (만료된 세션 기록은 지움)
     */
    public List<Session> sessions(Long userId) {
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(sessionsKey(userId));
        List<Session> sessions = new ArrayList<>();
        for (Map.Entry<Object, Object> entry : entries.entrySet()) {
            String sessionId = (String) entry.getKey();
            if (!Boolean.TRUE.equals(redisTemplate.hasKey(tokenKey(userId, sessionId)))) {
                redisTemplate.opsForHash().delete(sessionsKey(userId), sessionId);
                continue;
            }
            SessionInfo info = objectMapper.readValue((String) entry.getValue(), SessionInfo.class);
            sessions.add(new Session(sessionId, info.device(), info.ip(), info.createdAt(), info.lastUsedAt()));
        }
        sessions.sort((a, b) -> b.lastUsedAt().compareTo(a.lastUsedAt()));
        return sessions;
    }

    public boolean exists(Long userId, String sessionId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(tokenKey(userId, sessionId)));
    }

    public void delete(Long userId, String sessionId) {
        redisTemplate.delete(List.of(tokenKey(userId, sessionId), previousKey(userId, sessionId)));
        redisTemplate.opsForHash().delete(sessionsKey(userId), sessionId);
    }

    /**
     * 이 회원의 모든 세션 (세션 없이 만든 옛 토큰 키도 함께)
     */
    public void deleteAll(Long userId) {
        List<String> keys = new ArrayList<>(List.of(KEY + userId, PREVIOUS_KEY + userId, sessionsKey(userId)));
        for (Object sessionId : redisTemplate.opsForHash().keys(sessionsKey(userId))) {
            keys.add(tokenKey(userId, (String) sessionId));
            keys.add(previousKey(userId, (String) sessionId));
        }
        redisTemplate.delete(keys);
    }

    private void writeInfo(Long userId, String sessionId, SessionInfo info, Duration ttl) {
        redisTemplate.opsForHash().put(sessionsKey(userId), sessionId, objectMapper.writeValueAsString(info));
        redisTemplate.expire(sessionsKey(userId), ttl);
    }

    private SessionInfo readInfo(Long userId, String sessionId) {
        Object json = redisTemplate.opsForHash().get(sessionsKey(userId), sessionId);
        return json == null ? null : objectMapper.readValue((String) json, SessionInfo.class);
    }

    private static String tokenKey(Long userId, String sessionId) {
        return KEY + userId + ":" + sessionId;
    }

    private static String previousKey(Long userId, String sessionId) {
        return PREVIOUS_KEY + userId + ":" + sessionId;
    }

    private static String sessionsKey(Long userId) {
        return SESSIONS_KEY + userId;
    }
}
