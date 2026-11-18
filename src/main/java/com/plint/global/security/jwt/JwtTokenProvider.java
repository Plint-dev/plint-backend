package com.plint.global.security.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import lombok.Getter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * Access · Refresh Token 발급 · 검증 (HS256)
 */
@Component
@EnableConfigurationProperties(JwtProperties.class)
public class JwtTokenProvider {

    public static final String TOKEN_TYPE_CLAIM = "type";
    public static final String SESSION_CLAIM = "sid";
    public static final String ACCESS_TYPE = "access";
    public static final String REFRESH_TYPE = "refresh";

    private final JwtEncoder jwtEncoder;
    private final NimbusJwtDecoder jwtDecoder;

    @Getter
    private final SecretKey secretKey;

    @Getter
    private final JwtProperties properties;

    public JwtTokenProvider(JwtProperties properties) {
        this.properties = properties;
        this.secretKey = new SecretKeySpec(properties.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.jwtEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(secretKey));
        this.jwtDecoder = NimbusJwtDecoder.withSecretKey(secretKey).macAlgorithm(MacAlgorithm.HS256).build();
        // 만료는 직접 확인해 "만료"와 "위조 · 형식 오류"를 다른 에러로 구분
        this.jwtDecoder.setJwtValidator(jwt -> OAuth2TokenValidatorResult.success());
    }

    public String createAccessToken(Long userId) {
        return create(userId, ACCESS_TYPE, properties.accessTokenValidity());
    }

    public String createRefreshToken(Long userId) {
        return create(userId, REFRESH_TYPE, properties.refreshTokenValidity(), null);
    }

    /**
     * @param sessionId 로그인한 기기(세션). 재발급해도 같은 값을 이어 씀
     */
    public String createRefreshToken(Long userId, String sessionId) {
        return create(userId, REFRESH_TYPE, properties.refreshTokenValidity(), sessionId);
    }

    /**
     * @param sessionId 세션 없이 만든 옛 토큰이면 null
     */
    public record RefreshSession(Long userId, String sessionId) {
    }

    /**
     * @throws BusinessException 만료 · 위조 모두 {@code AUTH_401_REFRESH_EXPIRED} (다시 로그인)
     */
    public RefreshSession parseRefreshSession(String token) {
        Jwt jwt = decode(token, REFRESH_TYPE, ErrorCode.AUTH_401_REFRESH_EXPIRED, ErrorCode.AUTH_401_REFRESH_EXPIRED);
        return new RefreshSession(userId(jwt, ErrorCode.AUTH_401_REFRESH_EXPIRED), jwt.getClaimAsString(SESSION_CLAIM));
    }

    /**
     * @return 회원 ID
     * @throws BusinessException 만료 {@code AUTH_401_TOKEN_EXPIRED}, 그 외 {@code COMMON_401_UNAUTHORIZED}
     */
    public Long parseAccessToken(String token) {
        return parse(token, ACCESS_TYPE, ErrorCode.AUTH_401_TOKEN_EXPIRED, ErrorCode.COMMON_401_UNAUTHORIZED);
    }

    /**
     * @return 회원 ID
     * @throws BusinessException 만료 · 위조 모두 {@code AUTH_401_REFRESH_EXPIRED} (다시 로그인)
     */
    public Long parseRefreshToken(String token) {
        return parse(token, REFRESH_TYPE, ErrorCode.AUTH_401_REFRESH_EXPIRED, ErrorCode.AUTH_401_REFRESH_EXPIRED);
    }

    private Long parse(String token, String expectedType, ErrorCode expired, ErrorCode invalid) {
        return userId(decode(token, expectedType, expired, invalid), invalid);
    }

    private Jwt decode(String token, String expectedType, ErrorCode expired, ErrorCode invalid) {
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(token);
        } catch (JwtException e) {
            throw new BusinessException(invalid);
        }
        // Refresh Token을 Access Token 자리에 쓰는 것처럼 종류를 바꿔 쓰지 못하게
        if (!expectedType.equals(jwt.getClaimAsString(TOKEN_TYPE_CLAIM))) {
            throw new BusinessException(invalid);
        }
        if (jwt.getExpiresAt() == null || !jwt.getExpiresAt().isAfter(Instant.now())) {
            throw new BusinessException(expired);
        }
        return jwt;
    }

    private static Long userId(Jwt jwt, ErrorCode invalid) {
        try {
            return Long.valueOf(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw new BusinessException(invalid);
        }
    }

    private String create(Long userId, String type, Duration validity) {
        return create(userId, type, validity, null);
    }

    private String create(Long userId, String type, Duration validity, String sessionId) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder builder = JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString()) // 같은 초에 발급해도 토큰이 겹치지 않게
                .subject(String.valueOf(userId))
                .issuedAt(now)
                .expiresAt(now.plus(validity))
                .claim(TOKEN_TYPE_CLAIM, type);
        if (sessionId != null) {
            builder.claim(SESSION_CLAIM, sessionId);
        }
        JwtClaimsSet claims = builder.build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
