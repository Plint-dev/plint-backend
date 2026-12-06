package com.plint.infra.figma;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class FigmaClientTest {

    @Test
    void 미리보기_주소의_만료_시각을_쓴다() {
        String url = "https://api-cdn.figma.com/resize/images/1/abc?expiration=1796601600&signature=x&width=640";

        assertThat(FigmaClient.expiresAt(url, 3600)).isEqualTo(Instant.ofEpochSecond(1796601600));
    }

    @Test
    void 만료_시각이_없으면_cache_age만큼() {
        Instant before = Instant.now();

        Instant expiresAt = FigmaClient.expiresAt("https://api-cdn.figma.com/resize/images/1/abc", 3600);

        assertThat(expiresAt).isBetween(before.plusSeconds(3600), Instant.now().plusSeconds(3600));
    }
}
