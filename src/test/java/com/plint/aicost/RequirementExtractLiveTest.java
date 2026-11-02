package com.plint.aicost;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.repository.DocumentChunkRepository.StoredChunk;
import com.plint.domain.document.repository.DocumentChunkRepository.StoredSentence;
import com.plint.domain.requirement.service.RequirementExtractor;
import com.plint.domain.requirement.service.RequirementExtractor.Extracted;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 실제 Claude로 요구사항 추출 + OpenAI로 임베딩 확인 (돈이 나감, ./gradlew aiCostTest --tests '*RequirementExtractLiveTest')
 */
@Tag("ai-cost")
class RequirementExtractLiveTest {

    @Test
    void 실제_AI로_조각에서_요구사항을_뽑는다() throws IOException {
        RequirementExtractor extractor = new RequirementExtractor(
                new ClaudeClient(env("ANTHROPIC_API_KEY"), AiClients.MODEL), new ObjectMapper(), 2);
        List<StoredChunk> chunks = List.of(
                new StoredChunk(1L, 1, "반찬앱 > 1. 개요", List.of(
                        new StoredSentence(1, "반찬 픽업 예약 앱이다.", 0, 13))),
                new StoredChunk(2L, 2, "반찬앱 > 2. 주문", List.of(
                        new StoredSentence(2, "결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다.", 20, 56),
                        new StoredSentence(3, "이후에는 취소 버튼을 숨긴다.", 57, 73),
                        new StoredSentence(4, "정기 배송은 2차 오픈 때 지원한다.", 74, 93))));

        List<Extracted> result = extractor.extract(chunks, "반찬앱");

        result.forEach(System.out::println);
        assertThat(result).isNotEmpty();
        assertThat(result).allSatisfy(requirement -> {
            assertThat(requirement.sectionTitle()).isEqualTo("2. 주문");
            assertThat(requirement.priority()).isIn("MUST", "SHOULD", "COULD", "EXCLUDED");
        });

        OpenAiEmbeddingClient embeddingClient = new OpenAiEmbeddingClient(env("OPENAI_API_KEY"),
                AiClients.EMBEDDING_MODEL, "https://api.openai.com", 1000);
        List<float[]> embeddings = embeddingClient.embed(result.stream().map(Extracted::text).toList());
        assertThat(embeddings).hasSameSizeAs(result)
                .allSatisfy(vector -> assertThat(vector).hasSize(OpenAiEmbeddingClient.DIMENSIONS));
    }

    private static String env(String key) throws IOException {
        for (String line : Files.readAllLines(Path.of(".env"))) {
            if (line.startsWith(key + "=")) {
                return line.substring(key.length() + 1).trim();
            }
        }
        throw new IllegalStateException(key + "가 .env에 없음");
    }
}
