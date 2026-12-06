package com.plint.infra.figma;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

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

    @Test
    void 링크에_붙은_쿼리까지_통째로_보낸다() throws Exception {
        String link = "https://www.figma.com/design/JN58VjiEeyTstT3XlCWgrA/Plint?node-id=384-34616&t=abc-1";
        AtomicReference<String> received = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/oembed", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            received.set(URLDecoder.decode(query.substring("url=".length()), StandardCharsets.UTF_8));
            byte[] body = "{\"title\":\"Plint\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            FigmaClient client = new FigmaClient("http://127.0.0.1:" + server.getAddress().getPort(), new ObjectMapper());

            assertThat(client.preview(link)).hasValueSatisfying(preview -> {
                assertThat(preview.fileName()).isEqualTo("Plint");
                assertThat(preview.thumbnailUrl()).isNull();
            });
            assertThat(received.get()).isEqualTo(link);
        } finally {
            server.stop(0);
        }
    }
}
