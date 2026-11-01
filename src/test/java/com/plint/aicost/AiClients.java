package com.plint.aicost;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ThinkingConfigAdaptive;
import com.anthropic.models.messages.ThinkingConfigDisabled;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 측정용 Claude(Haiku 5.5) · OpenAI 임베딩 호출. 호출마다 토큰을 {@link UsageTally}에 쌓음
 */
class AiClients {

    static final String MODEL = "claude-haiku-5-5";
    static final String EMBEDDING_MODEL = "text-embedding-3-small";

    // 실수로 너무 많이 부르지 않게 한 번 실행에 쓸 수 있는 최대 금액
    private static final double BUDGET_USD = 3.0;

    private final AnthropicClient claude;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String openAiKey;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final UsageTally tally;

    AiClients(UsageTally tally) {
        Map<String, String> env = loadEnv();
        this.claude = AnthropicOkHttpClient.builder()
                .apiKey(env.get("ANTHROPIC_API_KEY"))
                .maxRetries(4)
                .timeout(Duration.ofMinutes(3))
                .build();
        this.openAiKey = env.get("OPENAI_API_KEY");
        this.tally = tally;
    }

    /**
     * @param thinking false면 생각 끔 + effort low (단순 추출 · 판정용)
     */
    String ask(String stage, String system, String user, boolean thinking, long maxTokens) {
        checkBudget();
        MessageCreateParams.Builder params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(maxTokens)
                // 같은 단계의 지시문은 매번 같아서 캐시해 둠 (Haiku 5.5는 512토큰 이상부터 캐시)
                .systemOfTextBlockParams(List.of(TextBlockParam.builder()
                        .text(system)
                        .cacheControl(CacheControlEphemeral.builder().build())
                        .build()))
                .addUserMessage(user);
        if (thinking) {
            params.thinking(ThinkingConfigAdaptive.builder().build());
        } else {
            params.thinking(ThinkingConfigDisabled.builder().build())
                    .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build());
        }

        long started = System.nanoTime();
        Message message = claude.messages().create(params.build());
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        var usage = message.usage();
        tally.addClaude(stage, usage.inputTokens(), usage.outputTokens(),
                usage.cacheReadInputTokens().orElse(0L), usage.cacheCreationInputTokens().orElse(0L), elapsedMs);

        StringBuilder text = new StringBuilder();
        message.content().forEach(block -> block.text().ifPresent(t -> text.append(t.text())));
        message.stopReason().ifPresent(reason -> {
            if (!"end_turn".equals(reason.toString())) {
                System.out.println("[경고] " + stage + " stop_reason=" + reason);
                tally.addTruncated(stage);
            }
        });
        return text.toString();
    }

    /**
     * 한 번에 여러 문장을 임베딩
     */
    List<float[]> embed(String stage, List<String> texts) {
        checkBudget();
        try {
            String body = objectMapper.writeValueAsString(Map.of("model", EMBEDDING_MODEL, "input", texts));
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/embeddings"))
                    .timeout(Duration.ofMinutes(1))
                    .header("Authorization", "Bearer " + openAiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            long started = System.nanoTime();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            long elapsedMs = (System.nanoTime() - started) / 1_000_000;
            if (response.statusCode() != 200) {
                throw new IllegalStateException("임베딩 실패: " + response.statusCode() + " " + response.body());
            }
            JsonNode json = objectMapper.readTree(response.body());
            tally.addEmbedding(stage, json.path("usage").path("total_tokens").asLong(), elapsedMs);

            List<float[]> vectors = new ArrayList<>();
            for (JsonNode item : json.path("data")) {
                JsonNode values = item.path("embedding");
                float[] vector = new float[values.size()];
                for (int i = 0; i < vector.length; i++) {
                    vector[i] = (float) values.get(i).asDouble();
                }
                vectors.add(vector);
            }
            return vectors;
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("임베딩 호출 실패", e);
        }
    }

    // 문서마다 tally가 따로라 실행 전체 합계로 확인
    private static void checkBudget() {
        if (UsageTally.runTotalCostUsd() > BUDGET_USD) {
            throw new IllegalStateException("측정 예산 $" + BUDGET_USD + " 초과, 중단");
        }
    }

    /**
     * 앞뒤 설명 · 코드 블록 표시를 떼고 JSON만 읽음. 못 읽으면 실패로 세고 null
     */
    JsonNode parseJson(String stage, String text) {
        int start = indexOfAny(text, '[', '{');
        int end = Math.max(text.lastIndexOf(']'), text.lastIndexOf('}'));
        if (start >= 0 && end > start) {
            try {
                return objectMapper.readTree(text.substring(start, end + 1));
            } catch (RuntimeException e) {
                // 아래에서 실패로 셈
            }
        }
        tally.addFailure(stage);
        return null;
    }

    private static int indexOfAny(String text, char a, char b) {
        int ia = text.indexOf(a);
        int ib = text.indexOf(b);
        if (ia < 0) {
            return ib;
        }
        return ib < 0 ? ia : Math.min(ia, ib);
    }

    // 프로젝트 루트의 .env (키 값은 출력하지 않음)
    private static Map<String, String> loadEnv() {
        Map<String, String> env = new HashMap<>(System.getenv());
        Path file = Path.of(".env");
        if (Files.exists(file)) {
            try {
                for (String line : Files.readAllLines(file)) {
                    int eq = line.indexOf('=');
                    if (eq > 0 && !line.startsWith("#")) {
                        env.putIfAbsent(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException(".env를 읽지 못함", e);
            }
        }
        for (String key : List.of("ANTHROPIC_API_KEY", "OPENAI_API_KEY")) {
            if (env.get(key) == null || env.get(key).isBlank()) {
                throw new IllegalStateException(key + "가 .env에 없음");
            }
        }
        return env;
    }
}
