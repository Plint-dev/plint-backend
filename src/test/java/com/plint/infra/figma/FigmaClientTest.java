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

    @Test
    void 파일_페이지의_touched_at을_마지막_편집_시각으로_읽는다() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            byte[] body = "<script>{\"can_edit\":false,\"touched_at\":\"2026-12-06T08:48:37Z\"}</script>"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            FigmaClient client = new FigmaClient("http://127.0.0.1:" + server.getAddress().getPort(), new ObjectMapper());

            assertThat(client.editedAt("https://www.figma.com/proto/Zz9Yy8Xx7Ww6Vv5Uu4Tt3S/장바구니?node-id=1-2"))
                    .contains(Instant.parse("2026-12-06T08:48:37Z"));
            assertThat(path.get()).isEqualTo("/design/Zz9Yy8Xx7Ww6Vv5Uu4Tt3S");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void 편집_시각이_없거나_형식이_다르면_빈_값() {
        assertThat(FigmaClient.touchedAt("<html></html>")).isEmpty();
        assertThat(FigmaClient.touchedAt("{\"touched_at\":\"어제\"}")).isEmpty();
    }
}
