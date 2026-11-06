package com.plint.domain.matching.repository;

import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * 프로필 GitHub 연결 요청 (Redis). 연결 시작 때 저장하고 콜백에서 한 번만 꺼냄
 */
@Repository
@RequiredArgsConstructor
public class GithubStateRepository {

    static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final String STATE_KEY = "match:github-state:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * @param redirect 연결 후 돌아갈 프론트엔드 경로
     */
    public record GithubState(Long userId, String redirect) {
    }

    public void save(String state, GithubState value) {
        redisTemplate.opsForValue().set(STATE_KEY + state, objectMapper.writeValueAsString(value), STATE_TTL);
    }

    /**
     * 꺼내면서 지움. 없거나 만료면 null
     */
    public GithubState consume(String state) {
        String value = redisTemplate.opsForValue().getAndDelete(STATE_KEY + state);
        return value == null ? null : objectMapper.readValue(value, GithubState.class);
    }
}
