package com.plint.global.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

class JwtTokenProviderTest {

    private static final String SECRET = "test-jwt-secret-must-be-at-least-32-bytes";

    private final JwtTokenProvider provider = new JwtTokenProvider(
            new JwtProperties(SECRET, Duration.ofMinutes(30), Duration.ofDays(14), false));

    private final NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(provider.getSecretKey()).build();

    @Test
    void Access_Token은_30분짜리_access_타입이다() {
        Jwt jwt = decoder.decode(provider.createAccessToken(31L));

        assertThat(jwt.getSubject()).isEqualTo("31");
        assertThat(jwt.getClaimAsString(JwtTokenProvider.TOKEN_TYPE_CLAIM)).isEqualTo(JwtTokenProvider.ACCESS_TYPE);
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void Refresh_Token은_14일짜리_refresh_타입이다() {
        Jwt jwt = decoder.decode(provider.createRefreshToken(31L));

        assertThat(jwt.getClaimAsString(JwtTokenProvider.TOKEN_TYPE_CLAIM)).isEqualTo(JwtTokenProvider.REFRESH_TYPE);
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofDays(14));
    }

    @Test
    void 같은_회원도_발급할_때마다_다른_토큰이다() {
        assertThat(provider.createRefreshToken(31L)).isNotEqualTo(provider.createRefreshToken(31L));
    }

    @Test
    void 발급한_토큰에서_회원_ID를_꺼낸다() {
        assertThat(provider.parseAccessToken(provider.createAccessToken(31L))).isEqualTo(31L);
        assertThat(provider.parseRefreshToken(provider.createRefreshToken(31L))).isEqualTo(31L);
    }

    @Test
    void 만료된_Access_Token은_만료_에러() {
        assertThatThrownBy(() -> provider.parseAccessToken(TestTokens.expiredAccessToken(provider.getSecretKey(), 31L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.AUTH_401_TOKEN_EXPIRED);
    }

    @Test
    void 다른_키로_서명한_토큰은_거부() {
        JwtTokenProvider other = new JwtTokenProvider(
                new JwtProperties("another-secret-key-that-is-32-bytes-long!", Duration.ofMinutes(30), Duration.ofDays(14), false));

        assertThatThrownBy(() -> provider.parseAccessToken(other.createAccessToken(31L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMMON_401_UNAUTHORIZED);
    }

    @Test
    void 토큰_종류를_바꿔_쓸_수_없다() {
        assertThatThrownBy(() -> provider.parseAccessToken(provider.createRefreshToken(31L)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> provider.parseRefreshToken(provider.createAccessToken(31L)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 서명_키가_32바이트보다_짧으면_시작하지_않는다() {
        assertThatThrownBy(() -> new JwtProperties("short", Duration.ofMinutes(30), Duration.ofDays(14), false))
                .isInstanceOf(IllegalStateException.class);
    }
}
