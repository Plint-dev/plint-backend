package com.plint.domain.document.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import com.plint.domain.document.service.DocumentSegmenter.Span;

/**
 * 원문(편집기 JSON)의 글자 위치 구간을 바꾼 문장으로 교체 (승인된 수정안을 원문에 반영할 때).
 * 위치는 DocumentSegmenter와 같은 기준(블록을 줄바꿈으로 이은 글).
 * <ul>
 *     <li>구간이 여러 블록에 걸치면(PDF 줄바꿈) 첫 블록 하나로 합침. 바뀐 블록의 글자 꾸밈(mark)은 사라짐</li>
 *     <li>구간 중간에 제목이 있으면 제목은 지우지 않고 그 앞 블록까지만 바꿈</li>
 *     <li>같은 블록에 걸친 구간은 하나로 합침. 겹치면 바꾼 문장을 순서대로 이어 쓰고, 안 겹치면 사이 글을 둠</li>
 * </ul>
 */
public final class ContentPatch {

    private ContentPatch() {
    }

    /**
     * @param key   결과에서 바뀐 위치를 찾을 때 쓰는 값 (요구사항 id 등)
     * @param start 바꿀 구간 시작 (포함)
     * @param end   바꿀 구간 끝 (제외)
     */
    public record Replacement(Long key, int start, int end, String text) {
    }

    /**
     * @param ranges 바꾼 문장이 들어간 새 위치 [start, end) (key별)
     */
    public record Result(String content, Map<Long, int[]> ranges, List<Region> regions) {

        /**
         * 바꾸기 전 시작 위치 → 새 위치. 바뀐 구간 안이면 그 구간 시작으로
         */
        public int mapStart(int position) {
            return map(position, true);
        }

        /**
         * 바꾸기 전 끝 위치 → 새 위치. 바뀐 구간 안이면 그 구간 끝으로
         */
        public int mapEnd(int position) {
            return map(position, false);
        }

        private int map(int position, boolean start) {
            int delta = 0;
            for (Region region : regions) {
                if (position >= region.oldEnd()) {
                    delta = region.newEnd() - region.oldEnd();
                    continue;
                }
                if (position > region.oldStart()) {
                    return start ? region.newStart() : region.newEnd();
                }
                break;
            }
            return position + delta;
        }
    }

    public record Region(int oldStart, int oldEnd, int newStart, int newEnd) {
    }

    /**
     * 원문에서 구간을 찾을 수 없을 때 (위치가 원문 밖이거나 제목 안)
     */
    public static class PatchException extends RuntimeException {
        private final Long key;

        PatchException(Long key, String message) {
            super(message);
            this.key = key;
        }

        public Long key() {
            return key;
        }
    }

    private record Pending(int start, int end, int firstBlock, int lastBlock, List<Long> keys, String text) {
    }

    public static Result apply(String content, List<Replacement> replacements, ObjectMapper objectMapper) {
        List<Span> spans = DocumentSegmenter.spans(content, objectMapper);
        List<Pending> pending = new ArrayList<>();
        for (Replacement replacement : replacements) {
            pending.add(locate(replacement, spans));
        }
        String oldPlain = plain(spans);
        List<Pending> merged = merge(pending, oldPlain);

        JsonNode doc = objectMapper.readTree(content);
        JsonNode nodes = doc.path("content");
        ArrayNode newNodes = objectMapper.createArrayNode();
        Map<Integer, Pending> byFirstNode = new HashMap<>();
        for (Pending region : merged) {
            byFirstNode.put(spans.get(region.firstBlock()).nodeIndex(), region);
        }

        List<Region> regions = new ArrayList<>();
        Map<Long, int[]> ranges = new LinkedHashMap<>();
        int delta = 0;
        int skipUntilNode = -1;
        for (int i = 0; i < nodes.size(); i++) {
            if (i <= skipUntilNode) {
                continue;
            }
            Pending region = byFirstNode.get(i);
            if (region == null) {
                newNodes.add(nodes.get(i));
                continue;
            }
            Span first = spans.get(region.firstBlock());
            Span last = spans.get(region.lastBlock());
            String text = region.text();
            String prefix = first.text().substring(0, region.start() - first.start());
            String suffix = last.text().substring(region.end() - last.start());
            newNodes.add(paragraph(nodes.get(i), prefix + text + suffix, objectMapper));
            skipUntilNode = last.nodeIndex();

            int newStart = region.start() + delta;
            int newEnd = newStart + text.length();
            regions.add(new Region(region.start(), region.end(), newStart, newEnd));
            region.keys().forEach(key -> ranges.put(key, new int[]{newStart, newEnd}));
            delta += text.length() - (region.end() - region.start());
        }

        ObjectNode newDoc = ((ObjectNode) doc).deepCopy();
        newDoc.set("content", newNodes);
        String newContent = objectMapper.writeValueAsString(newDoc);
        verify(oldPlain, newContent, merged, objectMapper);
        return new Result(newContent, ranges, List.copyOf(regions));
    }

    // 구간이 걸친 블록을 찾고, 중간에 제목이 있으면 그 앞 블록까지로 줄임
    private static Pending locate(Replacement replacement, List<Span> spans) {
        String text = replacement.text() == null ? "" : replacement.text().strip().replaceAll("\\s*\\R\\s*", " ");
        if (text.isEmpty()) {
            throw new PatchException(replacement.key(), "바꿀 문장이 비어 있음");
        }
        int first = -1;
        for (int i = 0; i < spans.size(); i++) {
            Span span = spans.get(i);
            if (span.start() <= replacement.start() && replacement.start() < span.end()) {
                first = i;
                break;
            }
        }
        if (first < 0 || spans.get(first).heading() || replacement.end() <= replacement.start()) {
            throw new PatchException(replacement.key(), "원문에서 위치를 찾을 수 없음");
        }
        int last = first;
        int end = Math.min(replacement.end(), spans.get(first).end());
        for (int i = first + 1; i < spans.size() && spans.get(i).start() < replacement.end(); i++) {
            Span span = spans.get(i);
            if (span.heading()) {
                break;
            }
            last = i;
            end = Math.min(replacement.end(), span.end());
        }
        return new Pending(replacement.start(), end, first, last, new ArrayList<>(List.of(replacement.key())), text);
    }

    /**
     * 같은 블록에 걸친 구간은 하나로. 겹치면 바꾼 문장을 원문 순서대로 띄어 잇고,
     * 겹치지 않으면 사이 글을 그대로 둠
     */
    private static List<Pending> merge(List<Pending> pending, String oldPlain) {
        List<Pending> sorted = new ArrayList<>(pending);
        sorted.sort(Comparator.comparingInt(Pending::start).thenComparingInt(Pending::end));
        List<Pending> merged = new ArrayList<>();
        for (Pending next : sorted) {
            if (!merged.isEmpty() && next.firstBlock() <= merged.getLast().lastBlock()) {
                Pending current = merged.removeLast();
                current.keys().addAll(next.keys());
                String between = next.start() < current.end() ? " " : oldPlain.substring(current.end(), next.start());
                boolean longer = next.end() > current.end();
                merged.add(new Pending(current.start(), longer ? next.end() : current.end(), current.firstBlock(),
                        longer ? next.lastBlock() : current.lastBlock(), current.keys(),
                        current.text() + between + next.text()));
            } else {
                merged.add(next);
            }
        }
        return merged;
    }

    // 문단이면 attrs(추출 확인 번호 등)를 살리고 글만 바꿈. 목록 · 표 같은 다른 블록은 문단으로 바꿈
    private static ObjectNode paragraph(JsonNode original, String text, ObjectMapper objectMapper) {
        ObjectNode paragraph = objectMapper.createObjectNode();
        paragraph.put("type", "paragraph");
        if ("paragraph".equals(original.path("type").asString("")) && original.has("attrs")) {
            paragraph.set("attrs", original.get("attrs").deepCopy());
        }
        ArrayNode children = paragraph.putArray("content");
        children.addObject().put("type", "text").put("text", text);
        return paragraph;
    }

    // 새 원문의 글이 "옛 글에서 구간만 바꾼 글"과 같은지 확인 (바꾼 문장이 제목으로 읽히는 경우 등)
    private static void verify(String oldPlain, String newContent, List<Pending> regions, ObjectMapper objectMapper) {
        StringBuilder expected = new StringBuilder();
        int cursor = 0;
        for (Pending region : regions) {
            expected.append(oldPlain, cursor, region.start()).append(region.text());
            cursor = region.end();
        }
        expected.append(oldPlain.substring(cursor));
        if (!expected.toString().equals(plain(DocumentSegmenter.spans(newContent, objectMapper)))) {
            throw new PatchException(regions.getFirst().keys().getFirst(), "바꾼 원문의 위치가 어긋남");
        }
    }

    private static String plain(List<Span> spans) {
        StringBuilder plain = new StringBuilder();
        for (Span span : spans) {
            if (!plain.isEmpty()) {
                plain.append('\n');
            }
            plain.append(span.text());
        }
        return plain.toString();
    }
}
