package com.plint.infra.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.IntStream;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 가짜 OpenAI 서버로 묶어 부르기 · 다시 시도 · 응답 검사 확인
 */
class OpenAiEmbeddingClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Queue<Integer> statuses = new ConcurrentLinkedQueue<>(); // 비어 있으면 200
    private final List<Integer> batchSizes = Collections.synchronizedList(new ArrayList<>());
    private volatile int dimensions = OpenAiEmbeddingClient.DIMENSIONS;
    private HttpServer server;
    private OpenAiEmbeddingClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            JsonNode request = objectMapper.readTree(exchange.getRequestBody().readAllBytes());
            Integer status = statuses.poll();
            byte[] body;
            if (status != null) {
                body = "{\"error\": {\"message\": \"fail\"}}".getBytes(StandardCharsets.UTF_8);
            } else {
                status = 200;
                int size = request.path("input").size();
                batchSizes.add(size);
                body = response(size).getBytes(StandardCharsets.UTF_8);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        client = new OpenAiEmbeddingClient("test-key", "text-embedding-3-small",
                "http://127.0.0.1:" + server.getAddress().getPort(), 1);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void 응답_index_순서대로_벡터를_돌려준다() {
        List<float[]> vectors = client.embed(List.of("a", "b", "c"));

        // 가짜 서버는 거꾸로 돌려주고 첫 값에 index를 넣음
        assertThat(vectors).extracting(vector -> vector[0]).containsExactly(0f, 1f, 2f);
        assertThat(vectors).allSatisfy(vector -> assertThat(vector).hasSize(1536));
    }

    @Test
    void 문장이_많으면_100개씩_묶어_부른다() {
        List<String> texts = IntStream.range(0, 250).mapToObj(i -> "문장 " + i).toList();

        assertThat(client.embed(texts)).hasSize(250);
        assertThat(batchSizes).containsExactly(100, 100, 50);
    }

    @Test
    void 호출_제한이나_서버_오류면_다시_시도한다() {
        statuses.addAll(List.of(429, 503));

        assertThat(client.embed(List.of("a"))).hasSize(1);
    }

    @Test
    void 잘못된_요청은_다시_시도하지_않고_실패한다() {
        statuses.addAll(List.of(400));

        assertThatThrownBy(() -> client.embed(List.of("a"))).isInstanceOf(AiCallException.class);
        assertThat(batchSizes).isEmpty();
    }

    @Test
    void 계속_실패하면_4번까지만_시도한다() {
        statuses.addAll(List.of(500, 500, 500, 500));

        assertThatThrownBy(() -> client.embed(List.of("a"))).isInstanceOf(AiCallException.class);
        assertThat(statuses).isEmpty();
    }

    @Test
    void 차원이_다르면_실패한다() {
        dimensions = 3;

        assertThatThrownBy(() -> client.embed(List.of("a"))).isInstanceOf(AiCallException.class);
    }

    @Test
    void 빈_목록이면_부르지_않는다() {
        assertThat(client.embed(List.of())).isEmpty();
        assertThat(batchSizes).isEmpty();
    }

    @Test
    void 키가_없으면_실패한다() {
        OpenAiEmbeddingClient noKey = new OpenAiEmbeddingClient("", "text-embedding-3-small", "http://127.0.0.1:1", 1);

        assertThatThrownBy(() -> noKey.embed(List.of("a"))).isInstanceOf(AiCallException.class);
    }

    private String response(int size) {
        StringBuilder json = new StringBuilder("{\"data\": [");
        for (int index = size - 1; index >= 0; index--) {
            json.append("{\"index\": ").append(index).append(", \"embedding\": [").append(index);
            for (int i = 1; i < dimensions; i++) {
                json.append(",0");
            }
            json.append("]}");
            if (index > 0) {
                json.append(',');
            }
        }
        return json.append("]}").toString();
    }
}
