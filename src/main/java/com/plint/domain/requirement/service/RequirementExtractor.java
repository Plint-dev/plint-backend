package com.plint.domain.requirement.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.repository.DocumentChunkRepository.StoredChunk;
import com.plint.domain.document.repository.DocumentChunkRepository.StoredSentence;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 조각마다 AI를 1번 불러 요구사항 · 분야 · 우선순위를 뽑음. 여러 조각을 동시에 부르고, 결과는 조각 순서대로.
 * 한 조각이라도 실패하면 전체 실패 (일부만 저장하지 않음)
 */
@Slf4j
@Component
public class RequirementExtractor {

    static final int SECTION_TITLE_LIMIT = 200;
    private static final long MAX_TOKENS = 8000;
    private static final Set<String> FIELDS = Set.of("POLICY", "UX", "TECH");
    private static final Set<String> PRIORITIES = Set.of("MUST", "SHOULD", "COULD", "EXCLUDED");
    private static final String PATH_SEPARATOR = " > ";

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;
    private final int concurrency;

    public RequirementExtractor(ClaudeClient claudeClient, ObjectMapper objectMapper,
                                @Value("${ai.extract.concurrency:4}") int concurrency) {
        this.claudeClient = claudeClient;
        this.objectMapper = objectMapper;
        this.concurrency = Math.max(1, concurrency);
    }

    /**
     * @param fields   POLICY / UX / TECH (AI 추천)
     * @param priority MUST / SHOULD / COULD / EXCLUDED (AI 추천)
     * @param start    근거 문장 첫 위치 (버전 원문 기준)
     * @param end      근거 문장 끝 위치
     */
    public record Extracted(String sectionTitle, String text, int start, int end, List<String> fields,
                            String priority) {
    }

    /**
     * @param documentTitle 섹션 경로 맨 앞에 붙은 기획서 제목 (프로젝트 이름)
     */
    public List<Extracted> extract(List<StoredChunk> chunks, String documentTitle) {
        return extract(chunks, documentTitle, ratio -> {
        });
    }

    /**
     * @param onProgress 문단 묶음이 끝날 때마다 끝난 비율(0~1)
     */
    public List<Extracted> extract(List<StoredChunk> chunks, String documentTitle,
                                   java.util.function.DoubleConsumer onProgress) {
        List<StoredChunk> targets = chunks.stream().filter(chunk -> !chunk.sentences().isEmpty()).toList();
        Semaphore permits = new Semaphore(concurrency);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<List<Extracted>>> futures = targets.stream()
                    .map(chunk -> executor.submit(() -> {
                        permits.acquire();
                        try {
                            return extract(chunk, documentTitle);
                        } finally {
                            permits.release();
                        }
                    }))
                    .toList();
            List<Extracted> result = new ArrayList<>();
            int done = 0;
            for (Future<List<Extracted>> future : futures) {
                try {
                    result.addAll(future.get());
                    onProgress.accept((double) ++done / futures.size());
                } catch (ExecutionException e) {
                    futures.forEach(other -> other.cancel(true));
                    throw e.getCause() instanceof RuntimeException runtime
                            ? runtime
                            : new AiCallException("요구사항 추출 실패", e.getCause());
                } catch (InterruptedException e) {
                    futures.forEach(other -> other.cancel(true));
                    Thread.currentThread().interrupt();
                    throw new AiCallException("요구사항 추출이 중단됨", e);
                }
            }
            return result;
        }
    }

    private List<Extracted> extract(StoredChunk chunk, String documentTitle) {
        String answer = claudeClient.askJson(RequirementPrompt.SYSTEM, RequirementPrompt.user(chunk),
                RequirementPrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            throw new AiCallException("AI 답을 JSON으로 읽지 못함: chunkSeq=" + chunk.seq(), e);
        }

        Map<Integer, StoredSentence> sentences = new HashMap<>();
        chunk.sentences().forEach(sentence -> sentences.put(sentence.seq(), sentence));
        String sectionTitle = sectionTitle(chunk.sectionPath(), documentTitle);

        List<Extracted> result = new ArrayList<>();
        for (JsonNode item : json.path("requirements")) {
            String text = item.path("text").asString("").strip();
            // 이 조각에 없는 번호는 버림 (AI가 지어낸 근거)
            List<StoredSentence> evidence = new ArrayList<>();
            for (JsonNode seq : item.path("sentences")) {
                StoredSentence sentence = sentences.get(seq.asInt(-1));
                if (sentence != null && !evidence.contains(sentence)) {
                    evidence.add(sentence);
                }
            }
            if (text.isEmpty() || evidence.isEmpty()) {
                log.warn("근거 없는 요구사항을 버림: chunkSeq={} text={}", chunk.seq(), text);
                continue;
            }
            Set<String> fields = new LinkedHashSet<>();
            for (JsonNode field : item.path("fields")) {
                if (FIELDS.contains(field.asString(""))) {
                    fields.add(field.asString());
                }
            }
            String priority = item.path("priority").asString("");
            int start = evidence.stream().mapToInt(StoredSentence::start).min().orElseThrow();
            int end = evidence.stream().mapToInt(StoredSentence::end).max().orElseThrow();
            result.add(new Extracted(sectionTitle, text, start, end, List.copyOf(fields),
                    PRIORITIES.contains(priority) ? priority : null));
        }
        return result;
    }

    /**
     * 섹션 경로의 맨 위 제목 ("반찬앱 > 2. 주문 > 2.1 취소" → "2. 주문"). 첫 제목 앞 글이면 기획서 제목
     */
    static String sectionTitle(String sectionPath, String documentTitle) {
        String title = sectionPath;
        String prefix = documentTitle + PATH_SEPARATOR;
        if (sectionPath.startsWith(prefix)) {
            String headings = sectionPath.substring(prefix.length());
            int next = headings.indexOf(PATH_SEPARATOR);
            title = next < 0 ? headings : headings.substring(0, next);
        }
        return title.length() > SECTION_TITLE_LIMIT ? title.substring(0, SECTION_TITLE_LIMIT) : title;
    }
}
