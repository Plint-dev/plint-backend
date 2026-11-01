package com.plint.aicost;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 단계별 호출 수 · 토큰 · 비용 합계 (여러 스레드에서 동시에 쌓음)
 */
class UsageTally {

    // 달러 / 100만 토큰. Haiku 5.5는 요청 하나가 10만 토큰 이하일 때 가격
    static final double HAIKU_INPUT = 0.10;
    static final double HAIKU_OUTPUT = 0.50;
    static final double HAIKU_CACHE_READ = HAIKU_INPUT * 0.1;
    static final double HAIKU_CACHE_WRITE = HAIKU_INPUT * 1.25; // 5분 캐시
    static final double EMBEDDING = 0.02;

    // 샘플 생성 · 문서별 측정을 모두 합친 이번 실행 전체 비용 (예산 확인용)
    private static double runTotalUsd;

    private final Map<String, Stage> stages = new LinkedHashMap<>();

    static synchronized double runTotalCostUsd() {
        return runTotalUsd;
    }

    private static synchronized void addToRun(double usd) {
        runTotalUsd += usd;
    }

    synchronized void addClaude(String stage, long input, long output, long cacheRead, long cacheWrite, long elapsedMs) {
        Stage s = stages.computeIfAbsent(stage, Stage::new);
        s.calls++;
        s.input += input;
        s.output += output;
        s.cacheRead += cacheRead;
        s.cacheWrite += cacheWrite;
        s.maxCallMs = Math.max(s.maxCallMs, elapsedMs);
        addToRun((input * HAIKU_INPUT + output * HAIKU_OUTPUT + cacheRead * HAIKU_CACHE_READ
                + cacheWrite * HAIKU_CACHE_WRITE) / 1_000_000);
    }

    synchronized void addEmbedding(String stage, long tokens, long elapsedMs) {
        Stage s = stages.computeIfAbsent(stage, Stage::new);
        s.calls++;
        s.embeddingTokens += tokens;
        s.maxCallMs = Math.max(s.maxCallMs, elapsedMs);
        addToRun(tokens * EMBEDDING / 1_000_000);
    }

    synchronized void addFailure(String stage) {
        stages.computeIfAbsent(stage, Stage::new).parseFailures++;
    }

    synchronized void addTruncated(String stage) {
        stages.computeIfAbsent(stage, Stage::new).truncated++;
    }

    synchronized void setWallMs(String stage, long wallMs) {
        stages.computeIfAbsent(stage, Stage::new).wallMs = wallMs;
    }

    synchronized Stage get(String stage) {
        return stages.getOrDefault(stage, new Stage(stage));
    }

    synchronized Map<String, Stage> snapshot() {
        return new LinkedHashMap<>(stages);
    }

    synchronized double totalCostUsd() {
        return stages.values().stream().mapToDouble(Stage::costUsd).sum();
    }

    static final class Stage {
        final String name;
        long calls;
        long input; // 캐시를 뺀 입력
        long output; // 생각 토큰 포함
        long cacheRead;
        long cacheWrite;
        long embeddingTokens;
        long maxCallMs;
        long wallMs;
        long parseFailures; // 응답을 JSON으로 못 읽은 수
        long truncated; // 출력 상한에 걸려 잘린 수

        Stage(String name) {
            this.name = name;
        }

        double costUsd() {
            return (input * HAIKU_INPUT + output * HAIKU_OUTPUT + cacheRead * HAIKU_CACHE_READ
                    + cacheWrite * HAIKU_CACHE_WRITE + embeddingTokens * EMBEDDING) / 1_000_000;
        }

        long totalInput() {
            return input + cacheRead + cacheWrite;
        }
    }
}
