package com.plint.global.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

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
    void 서명_키가_32바이트보다_짧으면_시작하지_않는다() {
        assertThatThrownBy(() -> new JwtProperties("short", Duration.ofMinutes(30), Duration.ofDays(14), false))
                .isInstanceOf(IllegalStateException.class);
    }
}
