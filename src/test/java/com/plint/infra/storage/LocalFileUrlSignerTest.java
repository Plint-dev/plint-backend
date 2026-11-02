package com.plint.infra.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import com.plint.global.security.jwt.JwtProperties;

class LocalFileUrlSignerTest {

    private static final JwtProperties JWT = new JwtProperties("test-secret-test-secret-test-secret-1234",
            Duration.ofMinutes(30), Duration.ofDays(14), false);
    private static final Instant NOW = Instant.parse("2026-11-02T00:00:00Z");

    private final LocalFileUrlSigner signer = signer(NOW);

    @Test
    void 서명한_링크는_만료_전까지_맞다() {
        UriComponents url = parse(signer.sign("projects/1/versions/2-a.pdf", Duration.ofMinutes(10)));

        assertThat(url.getPath()).isEqualTo("/api/v1/files");
        assertThat(url.getHost()).isEqualTo("localhost");
        assertThat(signer.verify(key(url), expires(url), signature(url))).isTrue();
        // 10분 뒤까지는 맞고 지나면 틀림
        assertThat(signer(NOW.plusSeconds(600)).verify(key(url), expires(url), signature(url))).isTrue();
        assertThat(signer(NOW.plusSeconds(601)).verify(key(url), expires(url), signature(url))).isFalse();
    }

    @Test
    void 키_만료_서명을_바꾸면_틀리다() {
        UriComponents url = parse(signer.sign("projects/1/versions/2-a.pdf", Duration.ofMinutes(10)));

        assertThat(signer.verify("projects/1/versions/3-b.pdf", expires(url), signature(url))).isFalse();
        assertThat(signer.verify(key(url), expires(url) + 3600, signature(url))).isFalse();
        assertThat(signer.verify(key(url), expires(url), signature(url) + "x")).isFalse();
        assertThat(signer.verify(key(url), expires(url), null)).isFalse();
    }

    @Test
    void 다른_서버_키로_서명한_링크는_틀리다() {
        JwtProperties other = new JwtProperties("other-secret-other-secret-other-secret-9",
                Duration.ofMinutes(30), Duration.ofDays(14), false);
        UriComponents url = parse(new LocalFileUrlSigner(other, "http://localhost:8080", Clock.fixed(NOW, ZoneOffset.UTC))
                .sign("projects/1/versions/2-a.pdf", Duration.ofMinutes(10)));

        assertThat(signer.verify(key(url), expires(url), signature(url))).isFalse();
    }

    private static LocalFileUrlSigner signer(Instant now) {
        return new LocalFileUrlSigner(JWT, "http://localhost:8080", Clock.fixed(now, ZoneOffset.UTC));
    }

    private static UriComponents parse(String url) {
        return UriComponentsBuilder.fromUriString(url).build(true);
    }

    private static String key(UriComponents url) {
        return java.net.URLDecoder.decode(url.getQueryParams().getFirst("key"), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static long expires(UriComponents url) {
        return Long.parseLong(url.getQueryParams().getFirst("expires"));
    }

    private static String signature(UriComponents url) {
        return url.getQueryParams().getFirst("signature");
    }
}
