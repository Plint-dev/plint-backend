package com.plint.domain.requirement.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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

import com.plint.domain.document.repository.DocumentChunkRepository.StoredSentence;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Judgment;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Pair;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

/**
 * 충돌 후보 쌍을 몇 개씩 묶어 LLM으로 판정 (#23). 묶음 여러 개를 동시에 보냄.
 * - 호출 자체가 실패하면(재시도 후에도) 전체 실패
 * - 답에서 빠진 쌍은 한 번 더 물어보고, 그래도 없으면 판정하지 않은 채로 둠 (작업은 계속)
 */
@Slf4j
@Component
public class ConflictJudge {

    private static final long MAX_TOKENS = 8000;
    private static final Set<String> CONFLICTS = Set.of("CONTRADICTION", "NUMERIC", "PRIORITY", "AMBIGUOUS");
    private static final Set<String> SEVERITIES = Set.of("HIGH", "MEDIUM", "LOW");
    private static final int TITLE_LIMIT = 200; // issues.title

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;
    private final int batchSize;
    private final int concurrency;

    public ConflictJudge(ClaudeClient claudeClient, ObjectMapper objectMapper,
                         @Value("${ai.conflict.judge-batch-size:10}") int batchSize,
                         @Value("${ai.conflict.judge-concurrency:4}") int concurrency) {
        this.claudeClient = claudeClient;
        this.objectMapper = objectMapper;
        this.batchSize = Math.max(1, batchSize);
        this.concurrency = Math.max(1, concurrency);
    }

    public List<Judgment> judge(List<Pair> pairs) {
        return judge(pairs, ratio -> {
        });
    }

    /**
     * @param onProgress 판정 묶음이 끝날 때마다 끝난 비율(0~1)
     */
    public List<Judgment> judge(List<Pair> pairs, java.util.function.DoubleConsumer onProgress) {
        List<List<Pair>> batches = new ArrayList<>();
        for (int from = 0; from < pairs.size(); from += batchSize) {
            batches.add(pairs.subList(from, Math.min(from + batchSize, pairs.size())));
        }
        Semaphore permits = new Semaphore(concurrency);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<List<Judgment>>> futures = batches.stream()
                    .map(batch -> executor.submit(() -> {
                        permits.acquire();
                        try {
                            return judgeWithRetry(batch);
                        } finally {
                            permits.release();
                        }
                    }))
                    .toList();
            List<Judgment> result = new ArrayList<>();
            int done = 0;
            for (Future<List<Judgment>> future : futures) {
                try {
                    result.addAll(future.get());
                    onProgress.accept((double) ++done / futures.size());
                } catch (ExecutionException e) {
                    futures.forEach(other -> other.cancel(true));
                    throw e.getCause() instanceof RuntimeException runtime
                            ? runtime
                            : new AiCallException("충돌 판정 실패", e.getCause());
                } catch (InterruptedException e) {
                    futures.forEach(other -> other.cancel(true));
                    Thread.currentThread().interrupt();
                    throw new AiCallException("충돌 판정이 중단됨", e);
                }
            }
            return result;
        }
    }

    // 답에서 빠진 쌍만 한 번 더
    private List<Judgment> judgeWithRetry(List<Pair> batch) {
        List<Judgment> judgments = new ArrayList<>(judgeBatch(batch));
        Set<Long> answered = new HashSet<>();
        judgments.forEach(judgment -> answered.add(judgment.candidateId()));
        List<Pair> missing = batch.stream().filter(pair -> !answered.contains(pair.candidateId())).toList();
        if (!missing.isEmpty()) {
            log.warn("판정 답에서 빠진 쌍을 다시 물어봄: {}쌍", missing.size());
            judgments.addAll(judgeBatch(missing));
            if (judgments.size() < batch.size()) {
                log.warn("판정하지 못한 쌍: {}쌍", batch.size() - judgments.size());
            }
        }
        return judgments;
    }

    private List<Judgment> judgeBatch(List<Pair> batch) {
        String answer = claudeClient.askJson(ConflictJudgePrompt.SYSTEM, ConflictJudgePrompt.user(batch),
                ConflictJudgePrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            log.warn("판정 답을 JSON으로 읽지 못함, 이 묶음은 빠진 것으로 처리: {}", e.getMessage());
            return List.of();
        }

        Map<Integer, Judgment> byPair = new HashMap<>();
        for (JsonNode item : json.path("judgments")) {
            int number = item.path("pair").asInt(-1);
            if (number < 1 || number > batch.size() || byPair.containsKey(number)) {
                continue; // 없는 번호 · 같은 쌍에 두 번 답한 것은 버림
            }
            Pair pair = batch.get(number - 1);
            byPair.put(number, judgment(pair, item));
        }
        return List.copyOf(byPair.values());
    }

    private static Judgment judgment(Pair pair, JsonNode item) {
        String type = item.path("type").asString("");
        if (!CONFLICTS.contains(type)) {
            return new Judgment(pair.candidateId(), "NONE", null, null, null, List.of());
        }
        String severity = item.path("severity").asString("");
        // 충돌인데 심각도를 NONE으로 답하면 가장 낮게
        String safeSeverity = SEVERITIES.contains(severity) ? severity : "LOW";

        Set<Integer> allowed = new HashSet<>();
        pair.a().sentences().stream().map(StoredSentence::seq).forEach(allowed::add);
        pair.b().sentences().stream().map(StoredSentence::seq).forEach(allowed::add);
        Set<Integer> sentences = new LinkedHashSet<>();
        for (JsonNode seq : item.path("sentences")) {
            if (allowed.contains(seq.asInt(-1))) {
                sentences.add(seq.asInt());
            }
        }
        // 근거 번호가 없거나 모두 엉뚱하면 양쪽 원문 전체를 근거로
        if (sentences.isEmpty()) {
            sentences.addAll(allowed.stream().sorted().toList());
        }
        String reason = item.path("reason").asString("").strip();
        return new Judgment(pair.candidateId(), type, safeSeverity, title(item, pair), reason.isEmpty() ? null : reason,
                List.copyOf(sentences));
    }

    // 제목이 없으면 두 요구사항 문장을 이어 씀 (issues.title 200자)
    private static String title(JsonNode item, Pair pair) {
        String title = item.path("title").asString("").strip();
        if (title.isEmpty()) {
            title = pair.a().text() + " ↔ " + pair.b().text();
        }
        return title.length() > TITLE_LIMIT ? title.substring(0, TITLE_LIMIT - 1) + "…" : title;
    }
}
