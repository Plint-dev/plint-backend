package com.plint.infra.ai;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * OpenAI 임베딩 호출. 여러 문장을 묶어 부르고, 429 · 5xx · 연결 오류는 잠깐 쉬었다 다시 시도
 */
@Slf4j
@Component
public class OpenAiEmbeddingClient {

    public static final int DIMENSIONS = 1536; // requirement_revisions.embedding VECTOR(1536)
    static final int BATCH_SIZE = 100;
    private static final int MAX_ATTEMPTS = 4;
    private static final long FIRST_BACKOFF_MS = 1000;

    private final String apiKey;
    private final String model;
    private final RestClient restClient;
    private final long backoffMs;

    public OpenAiEmbeddingClient(@Value("${ai.openai.api-key:}") String apiKey,
                                 @Value("${ai.openai.embedding-model:text-embedding-3-small}") String model,
                                 @Value("${ai.openai.base-url:https://api.openai.com}") String baseUrl,
                                 @Value("${ai.openai.retry-backoff-ms:" + FIRST_BACKOFF_MS + "}") long backoffMs) {
        this.apiKey = apiKey;
        this.model = model;
        this.backoffMs = backoffMs;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(10));
        requestFactory.setReadTimeout(Duration.ofMinutes(1));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    /**
     * @return 문장 순서대로 1536차원 벡터
     */
    public List<float[]> embed(List<String> texts) {
        if (texts.isEmpty()) {
            return List.of();
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new AiCallException("OPENAI_API_KEY가 설정되지 않음");
        }
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += BATCH_SIZE) {
            vectors.addAll(embedBatch(texts.subList(from, Math.min(from + BATCH_SIZE, texts.size()))));
        }
        return vectors;
    }

    private List<float[]> embedBatch(List<String> texts) {
        for (int attempt = 1; ; attempt++) {
            try {
                return parse(call(texts), texts.size());
            } catch (HttpClientErrorException e) {
                if (e.getStatusCode().value() != 429 || attempt >= MAX_ATTEMPTS) {
                    throw new AiCallException("임베딩 호출 실패: " + e.getStatusCode(), e);
                }
                log.warn("임베딩 호출 제한(429), 다시 시도: attempt={}", attempt);
            } catch (HttpServerErrorException | ResourceAccessException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw new AiCallException("임베딩 호출 실패", e);
                }
                log.warn("임베딩 호출 오류, 다시 시도: attempt={} error={}", attempt, e.getMessage());
            }
            sleep(backoffMs << (attempt - 1));
        }
    }

    private JsonNode call(List<String> texts) {
        return restClient.post()
                .uri("/v1/embeddings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", model, "input", texts))
                .retrieve()
                .body(JsonNode.class);
    }

    // 응답의 index 순서로 맞추고, 개수 · 차원이 다르면 실패
    private static List<float[]> parse(JsonNode json, int expected) {
        float[][] vectors = new float[expected][];
        for (JsonNode item : json.path("data")) {
            int index = item.path("index").asInt(-1);
            JsonNode values = item.path("embedding");
            if (index < 0 || index >= expected || values.size() != DIMENSIONS) {
                throw new AiCallException("임베딩 응답 형식이 다름: index=" + index + " size=" + values.size());
            }
            float[] vector = new float[DIMENSIONS];
            for (int i = 0; i < DIMENSIONS; i++) {
                vector[i] = (float) values.get(i).asDouble();
            }
            vectors[index] = vector;
        }
        for (float[] vector : vectors) {
            if (vector == null) {
                throw new AiCallException("임베딩 응답 개수가 다름: expected=" + expected);
            }
        }
        return List.of(vectors);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException("임베딩 다시 시도가 중단됨", e);
        }
    }
}
