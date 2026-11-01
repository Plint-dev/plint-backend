package com.plint.aicost;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * AI 토큰 사용량 측정 (실제 API 호출, 몇십 센트). ./gradlew aiCostTest 로만 실행되고 평소 테스트 · CI에서는 빠짐.
 * 결과는 build/ai-cost/report.md
 *
 * 단계: ① 업로드 직후(조각별 추출 → 임베딩 → 비슷한 쌍만 충돌 판정) ② 이슈 처음 열 때(관점 · 선택지) ③ 결정 후(태스크)
 */
@Tag("ai-cost")
class AiTokenUsageTest {

    private static final Path OUT = Path.of("build/ai-cost");
    private static final int CHUNK_CHARS = 3000;
    private static final int NEIGHBORS = 3; // 요구사항마다 가장 비슷한 3개와만 비교
    private static final double MIN_SIMILARITY = 0.55;
    private static final int MAX_PAIRS = 120;
    private static final int PERSPECTIVE_ISSUES = 3; // 문서마다 ②를 측정할 이슈 수
    private static final int PARALLEL = 4;

    private final StringBuilder report = new StringBuilder();
    private final StringBuilder details = new StringBuilder();

    @Test
    void 단계별_토큰_사용량을_측정한다() throws Exception {
        Files.createDirectories(OUT);
        UsageTally sampleTally = new UsageTally();
        AiClients sampleAi = new AiClients(sampleTally);

        report.append("# AI 토큰 사용량 측정 결과\n\n")
                .append("- 모델: `").append(AiClients.MODEL).append("` · 임베딩: `").append(AiClients.EMBEDDING_MODEL).append("`\n")
                .append("- 조각 크기: 약 ").append(CHUNK_CHARS).append("자 · 판정 후보: 요구사항마다 가까운 ")
                .append(NEIGHBORS).append("개 (유사도 ").append(MIN_SIMILARITY).append(" 이상, 최대 ").append(MAX_PAIRS).append("쌍)\n\n");

        for (SampleDocs.Outline outline : SampleDocs.OUTLINES) {
            String doc = SampleDocs.load(outline, sampleAi);
            measure(outline, doc, false);
            // 생각(thinking)을 켰을 때 차이는 보통 문서로만 비교
            if (outline.id().equals("medium")) {
                measure(outline, doc, true);
            }
        }
        if (sampleTally.totalCostUsd() > 0) {
            report.append("\n샘플 기획서 생성 비용(측정 제외): $").append(fmt(sampleTally.totalCostUsd())).append("\n");
        }

        Files.writeString(OUT.resolve("report.md"), report.toString());
        Files.writeString(OUT.resolve("details.md"), details.toString());
        System.out.println(report);
    }

    private void measure(SampleDocs.Outline outline, String doc, boolean thinking) throws Exception {
        UsageTally tally = new UsageTally();
        AiClients ai = new AiClients(tally);
        String label = outline.id() + (thinking ? " (생각 켬)" : "");
        List<String> chunks = chunk(doc);

        // ① 추출
        List<JsonNode> requirements = new ArrayList<>();
        long started = System.currentTimeMillis();
        for (String result : runParallel(chunks.stream()
                .<Callable<String>>map(c -> () -> ai.ask("①추출", Prompts.EXTRACT, c, thinking, 32000))
                .toList())) {
            JsonNode parsed = ai.parseJson("①추출", result);
            if (parsed != null) {
                parsed.forEach(requirements::add);
            }
        }
        tally.setWallMs("①추출", System.currentTimeMillis() - started);

        // ① 임베딩 → 비슷한 쌍 고르기
        started = System.currentTimeMillis();
        List<String> texts = requirements.stream().map(r -> r.path("text").asString()).toList();
        List<float[]> vectors = ai.embed("①임베딩", texts);
        tally.setWallMs("①임베딩", System.currentTimeMillis() - started);
        List<int[]> pairs = candidatePairs(vectors);

        // ① 충돌 판정
        started = System.currentTimeMillis();
        List<Callable<String>> judges = pairs.stream().<Callable<String>>map(p -> () -> ai.ask("①판정", Prompts.JUDGE,
                "요구사항 A: %s\n근거 A: %s\n\n요구사항 B: %s\n근거 B: %s".formatted(
                        texts.get(p[0]), requirements.get(p[0]).path("source").asString(),
                        texts.get(p[1]), requirements.get(p[1]).path("source").asString()),
                thinking, thinking ? 8000 : 1500)).toList();
        List<String> verdicts = runParallel(judges);
        tally.setWallMs("①판정", System.currentTimeMillis() - started);

        List<Conflict> conflicts = new ArrayList<>();
        for (int i = 0; i < pairs.size(); i++) {
            JsonNode verdict = ai.parseJson("①판정", verdicts.get(i));
            if (verdict != null && !"NONE".equals(verdict.path("type").asString("NONE"))) {
                conflicts.add(new Conflict(texts.get(pairs.get(i)[0]), texts.get(pairs.get(i)[1]),
                        verdict.path("type").asString(), verdict.path("severity").asString(), verdict.path("reason").asString()));
            }
        }
        conflicts.sort(Comparator.comparing(c -> severityRank(c.severity())));

        // ② 이슈 처음 열 때 · ③ 결정 후 (생각 켬: 판단이 필요한 단계라 기본값 그대로)
        String firstOption;
        if (!thinking) {
            started = System.currentTimeMillis();
            List<Conflict> opened = conflicts.subList(0, Math.min(PERSPECTIVE_ISSUES, conflicts.size()));
            // 충돌을 하나도 못 찾아도 ②③ 비용은 재야 해서 심어 둔 충돌로 대신 측정
            if (opened.isEmpty()) {
                opened = outline.plantedConflicts().stream().limit(PERSPECTIVE_ISSUES)
                        .map(planted -> new Conflict(planted, "", "CONTRADICTION", "HIGH", "심어 둔 충돌 (탐지 실패로 대신 측정)"))
                        .toList();
                report.append("> ").append(label).append(": 충돌을 찾지 못해 ②③은 심어 둔 충돌로 대신 측정\n\n");
            }
            List<String> perspectives = runParallel(opened.stream().<Callable<String>>map(c -> () ->
                    ai.ask("②관점·선택지", Prompts.PERSPECTIVES, c.asIssue(), true, 6000)).toList());
            tally.setWallMs("②관점·선택지", (System.currentTimeMillis() - started));

            if (!opened.isEmpty()) {
                JsonNode parsed = ai.parseJson("②관점·선택지", perspectives.get(0));
                JsonNode options = parsed == null ? null : parsed.path("options");
                firstOption = options == null || options.isEmpty() ? "첫 번째 선택지로 결정" : options.get(0).toString();
                started = System.currentTimeMillis();
                ai.ask("③태스크", Prompts.TASKS, "결정: %s\n\n%s".formatted(firstOption, opened.get(0).asIssue()), true, 6000);
                tally.setWallMs("③태스크", System.currentTimeMillis() - started);
            }
        }

        appendReport(label, outline, doc, chunks.size(), requirements.size(), pairs.size(), conflicts, tally);
        appendDetails(label, outline, conflicts);
        // 중간에 실패해도 앞 문서 결과는 남게 매번 저장
        Files.writeString(OUT.resolve("report.md"), report.toString());
        Files.writeString(OUT.resolve("details.md"), details.toString());
    }

    // "## " 섹션 단위로 나누고, 작은 섹션은 이어 붙여 약 CHUNK_CHARS자로 맞춤
    private List<String> chunk(String doc) {
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String section : doc.split("(?m)^(?=## )")) {
            if (current.length() > 0 && current.length() + section.length() > CHUNK_CHARS) {
                chunks.add(current.toString());
                current.setLength(0);
            }
            current.append(section);
        }
        if (current.length() > 0) {
            chunks.add(current.toString());
        }
        return chunks;
    }

    private List<int[]> candidatePairs(List<float[]> vectors) {
        Set<Long> seen = new HashSet<>();
        List<int[]> pairs = new ArrayList<>();
        List<double[]> scored = new ArrayList<>();
        for (int i = 0; i < vectors.size(); i++) {
            List<double[]> neighbors = new ArrayList<>();
            for (int j = 0; j < vectors.size(); j++) {
                if (i != j) {
                    neighbors.add(new double[]{j, cosine(vectors.get(i), vectors.get(j))});
                }
            }
            neighbors.sort((a, b) -> Double.compare(b[1], a[1]));
            for (double[] n : neighbors.subList(0, Math.min(NEIGHBORS, neighbors.size()))) {
                int a = Math.min(i, (int) n[0]);
                int b = Math.max(i, (int) n[0]);
                if (n[1] >= MIN_SIMILARITY && seen.add((long) a * 100_000 + b)) {
                    scored.add(new double[]{a, b, n[1]});
                }
            }
        }
        scored.sort((x, y) -> Double.compare(y[2], x[2]));
        for (double[] s : scored.subList(0, Math.min(MAX_PAIRS, scored.size()))) {
            pairs.add(new int[]{(int) s[0], (int) s[1]});
        }
        return pairs;
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static <T> List<T> runParallel(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL);
        try {
            List<T> results = new ArrayList<>();
            for (Future<T> future : pool.invokeAll(tasks)) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdown();
        }
    }

    private void appendReport(String label, SampleDocs.Outline outline, String doc, int chunks, int requirements,
                              int pairs, List<Conflict> conflicts, UsageTally tally) {
        report.append("## ").append(label).append(" — ").append(outline.title()).append("\n\n")
                .append("- 글자 수: ").append(doc.length()).append("자 · 조각 ").append(chunks).append("개 · 요구사항 ")
                .append(requirements).append("개 · 판정 후보 ").append(pairs).append("쌍 · 충돌 ").append(conflicts.size())
                .append("건 (심어 둔 충돌 ").append(outline.plantedConflicts().size()).append("건)\n\n")
                .append("| 단계 | 호출 | 입력 토큰 (캐시 읽기 / 쓰기) | 출력 토큰 | 임베딩 토큰 | 비용 | 전체 시간 | 가장 느린 호출 | 잘림 · 읽기 실패 |\n")
                .append("| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
        long calls = 0;
        long input = 0;
        long output = 0;
        long embedding = 0;
        for (Map.Entry<String, UsageTally.Stage> entry : tally.snapshot().entrySet()) {
            UsageTally.Stage s = entry.getValue();
            report.append("| ").append(s.name).append(" | ").append(s.calls).append(" | ")
                    .append(s.totalInput()).append(" (").append(s.cacheRead).append(" / ").append(s.cacheWrite).append(") | ")
                    .append(s.output).append(" | ").append(s.embeddingTokens).append(" | $").append(fmt(s.costUsd()))
                    .append(" | ").append(sec(s.wallMs)).append(" | ").append(sec(s.maxCallMs))
                    .append(" | ").append(s.truncated).append(" · ").append(s.parseFailures).append(" |\n");
            calls += s.calls;
            input += s.totalInput();
            output += s.output;
            embedding += s.embeddingTokens;
        }
        report.append("| **합계** | ").append(calls).append(" | ").append(input).append(" | ").append(output).append(" | ")
                .append(embedding).append(" | **$").append(fmt(tally.totalCostUsd())).append("** | | | |\n\n");
    }

    private void appendDetails(String label, SampleDocs.Outline outline, List<Conflict> conflicts) {
        details.append("## ").append(label).append("\n\n심어 둔 충돌:\n");
        outline.plantedConflicts().forEach(c -> details.append("- ").append(c).append("\n"));
        details.append("\n찾은 충돌:\n");
        for (Conflict c : conflicts) {
            details.append("- [").append(c.type()).append(" · ").append(c.severity()).append("] ")
                    .append(c.a()).append(" ↔ ").append(c.b()).append(" — ").append(c.reason()).append("\n");
        }
        details.append("\n");
    }

    private static int severityRank(String severity) {
        return switch (severity) {
            case "HIGH" -> 0;
            case "MEDIUM" -> 1;
            default -> 2;
        };
    }

    private static String fmt(double usd) {
        return String.format("%.4f", usd);
    }

    private static String sec(long ms) {
        return String.format("%.1f초", ms / 1000.0);
    }

    private record Conflict(String a, String b, String type, String severity, String reason) {

        String asIssue() {
            return "충돌 유형: %s\n심각도: %s\n이유: %s\n\n요구사항 A: %s\n요구사항 B: %s".formatted(type, severity, reason, a, b);
        }
    }
}
