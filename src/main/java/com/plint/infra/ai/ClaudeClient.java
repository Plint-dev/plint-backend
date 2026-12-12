package com.plint.infra.ai;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ThinkingConfigBetweenTools;

/**
 * Claude 호출. 정해진 JSON 모양(schema)으로만 답을 받음
 */
@Slf4j
@Component
public class ClaudeClient {

    private final String apiKey;
    private final String model;
    private volatile AnthropicClient client;

    public ClaudeClient(@Value("${ai.anthropic.api-key:}") String apiKey,
                        @Value("${ai.anthropic.model:claude-sonnet-5-5}") String model) {
        this.apiKey = apiKey;
        this.model = model;
    }

    /**
     * 생각은 도구 사이에서만 + effort low (단순 추출 · 판정용). Sonnet은 생각 끔(disabled)을 받지 않고,
     * 도구를 쓰지 않으니 사실상 생각 없이 답함. 지시문(system)은 매번 같아서 캐시해 둠
     *
     * @return schema에 맞는 JSON 글
     */
    public String askJson(String system, String user, Map<String, Object> schema, long maxTokens) {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(maxTokens)
                .systemOfTextBlockParams(List.of(TextBlockParam.builder()
                        .text(system)
                        .cacheControl(CacheControlEphemeral.builder().build())
                        .build()))
                .addUserMessage(user)
                .thinking(ThinkingConfigBetweenTools.builder().build())
                .outputConfig(OutputConfig.builder()
                        .effort(OutputConfig.Effort.LOW)
                        .format(JsonOutputFormat.builder()
                                .schema(schema(schema))
                                .build())
                        .build())
                .build();

        Message message = client().messages().create(params);
        StopReason stopReason = message.stopReason().orElse(null);
        if (!StopReason.END_TURN.equals(stopReason)) {
            // 길이 초과(max_tokens) · 거절(refusal)이면 JSON이 온전하지 않음
            throw new AiCallException("AI 답이 끝까지 오지 않음: stop_reason=" + stopReason);
        }
        var usage = message.usage();
        log.info("Claude 호출: input={} output={} cacheRead={}", usage.inputTokens(), usage.outputTokens(),
                usage.cacheReadInputTokens().orElse(0L));

        StringBuilder text = new StringBuilder();
        message.content().forEach(block -> block.text().ifPresent(t -> text.append(t.text())));
        return text.toString();
    }

    private static JsonOutputFormat.Schema schema(Map<String, Object> schema) {
        JsonOutputFormat.Schema.Builder builder = JsonOutputFormat.Schema.builder();
        schema.forEach((key, value) -> builder.putAdditionalProperty(key, JsonValue.from(value)));
        return builder.build();
    }

    // 키가 없어도 서버는 뜨게, 처음 부를 때 만듦
    private AnthropicClient client() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    if (apiKey == null || apiKey.isBlank()) {
                        throw new AiCallException("ANTHROPIC_API_KEY가 설정되지 않음");
                    }
                    client = AnthropicOkHttpClient.builder()
                            .apiKey(apiKey)
                            .maxRetries(4) // 429 · 5xx · 연결 오류는 SDK가 다시 시도
                            .timeout(Duration.ofMinutes(2))
                            .build();
                }
            }
        }
        return client;
    }
}
