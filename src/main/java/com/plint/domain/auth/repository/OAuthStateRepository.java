package com.plint.domain.auth.repository;

import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * Google 로그인 요청 정보 (Redis). 로그인 주소를 만들 때 저장하고 콜백에서 한 번만 꺼냄
 */
@Repository
@RequiredArgsConstructor
public class OAuthStateRepository {

    // Google 로그인 화면에서 머무를 수 있는 시간
    public static final Duration STATE_TTL = Duration.ofMinutes(10);

    private static final String STATE_KEY = "auth:oauth-state:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public void save(String state, OAuthState value) {
        redisTemplate.opsForValue().set(STATE_KEY + state, objectMapper.writeValueAsString(value), STATE_TTL);
    }

    /**
     * 꺼내면서 지움 (같은 state로 두 번 들어오지 못하게). 없거나 만료면 null
     */
    public OAuthState consume(String state) {
        String value = redisTemplate.opsForValue().getAndDelete(STATE_KEY + state);
        return value == null ? null : objectMapper.readValue(value, OAuthState.class);
    }

    public record OAuthState(
            String nonce,
            String redirect, // 로그인 후 돌아갈 프론트엔드 경로
            String inviteToken // 초대 링크로 들어온 경우 로그인 뒤 프론트엔드로 돌려줌
    ) {
    }
}
