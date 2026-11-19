package com.plint.domain.document.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 원문(편집기 JSON)을 섹션 → 조각 → 문장으로 나눔 (AI 없이 제목 · 번호 규칙으로).
 * 위치는 원문 블록을 줄바꿈으로 이은 글(plain text) 기준
 */
public final class DocumentSegmenter {

    // 조각 하나의 최대 글자 수 (AI 호출 1번 분량). 한 섹션이 이보다 길면 문단 경계에서 나눔
    static final int CHUNK_LIMIT = 3000;
    private static final int HEADING_MAX_LENGTH = 40;
    private static final String PATH_SEPARATOR = " > ";
    private static final int MAX_PATH_LENGTH = 500;

    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^(#{1,6})\\s+(.+)$");
    private static final Pattern NUMBERED_HEADING = Pattern.compile("^(\\d+(?:\\.\\d+)*)\\.?\\s+\\S.*$");
    private static final Pattern CHAPTER_HEADING = Pattern.compile("^제\\s*\\d+\\s*([장절])\\s*.*$");
    private static final Pattern ROMAN_HEADING = Pattern.compile("^[IVXⅠ-Ⅻ]+\\.\\s+\\S.*$");
    // 문장이 끝나는 모양이면 번호가 있어도 제목이 아니라 목록 항목 ("개요" · "필요"처럼 요로 끝나는 명사는 제목일 수 있어 뺌)
    private static final Pattern HEADING_SENTENCE_END = Pattern.compile("(다|함|됨)$|[.!?]$");
    // 줄이 문장으로 끝났는지 ("~임" · "~음" 같은 개조식 끝맺음 포함)
    private static final Pattern LINE_SENTENCE_END = Pattern.compile("(다|함|됨|음|임)$|[.!?]$");
    private static final Pattern LIST_ITEM = Pattern.compile("^\\s*([-•·*○●▪◦]|\\d+[.)]|[가-힣][.)]|\\(\\d+\\))\\s");

    private DocumentSegmenter() {
    }

    public record Segmented(String plainText, List<Chunk> chunks) {
    }

    public record Chunk(String sectionPath, String text, int start, int end, List<Sentence> sentences) {
    }

    public record Sentence(String text, int start, int end) {
    }

    /**
     * 원문 화면용: 최상위 섹션 제목(원문 순서)과 추출 확인 항목 번호별 글자 위치 [start, end]
     */
    public record Layout(List<String> sections, Map<Integer, int[]> checkRanges) {
    }

    /**
     * 원문 블록 하나의 위치. nodeIndex는 편집기 JSON 최상위 content 안의 순서 (빈 블록도 셈)
     */
    public record Span(int nodeIndex, String text, int start, int end, boolean heading) {
    }

    /**
     * @param tableRow 표 확인 항목의 행 (줄마다 한 문장)
     * @param excluded 분석에서 뺀 확인 항목의 문단 (위치는 남고 조각 · 문장에서 빠짐)
     */
    private record Block(int nodeIndex, String text, int start, int end, int headingLevel, Integer check,
                         boolean tableRow, boolean excluded) {
        boolean isHeading() {
            return headingLevel > 0;
        }
    }

    /**
     * @param topTitle 최상위 제목 (첫 제목 앞 글이면 null)
     */
    private record Section(String path, String topPath, String topTitle, List<Block> blocks, boolean afterExcluded) {
        int start() {
            return blocks.getFirst().start();
        }

        int end() {
            return blocks.getLast().end();
        }

        int length() {
            return end() - start();
        }
    }

    public static Segmented segment(String content, String documentTitle, ObjectMapper objectMapper) {
        List<Block> blocks = blocks(objectMapper.readTree(content));
        StringBuilder plain = new StringBuilder();
        for (Block block : blocks) {
            if (!plain.isEmpty()) {
                plain.append('\n');
            }
            plain.append(block.text());
        }
        String plainText = plain.toString();
        List<Chunk> chunks = chunks(sections(blocks.stream().filter(block -> !block.excluded()).toList(),
                blocks, documentTitle), plainText);
        return new Segmented(plainText, chunks);
    }

    /**
     * 위치는 segment와 같은 기준 (조각 · 문장 · 요구사항 위치와 맞음)
     */
    public static Layout layout(String content, String documentTitle, ObjectMapper objectMapper) {
        List<Block> blocks = blocks(objectMapper.readTree(content));
        LinkedHashSet<String> sections = new LinkedHashSet<>();
        for (Section section : sections(blocks, blocks, documentTitle)) {
            if (section.topTitle() != null) {
                sections.add(section.topTitle());
            }
        }
        Map<Integer, int[]> checkRanges = new LinkedHashMap<>();
        for (Block block : blocks) {
            if (block.check() != null) {
                checkRanges.merge(block.check(), new int[]{block.start(), block.end()},
                        (a, b) -> new int[]{Math.min(a[0], b[0]), Math.max(a[1], b[1])});
            }
        }
        return new Layout(List.copyOf(sections), checkRanges);
    }

    /**
     * 위치는 segment와 같은 기준. 원문 일부를 바꿀 때 블록을 찾는 데 씀
     */
    public static List<Span> spans(String content, ObjectMapper objectMapper) {
        return blocks(objectMapper.readTree(content)).stream()
                .map(block -> new Span(block.nodeIndex(), block.text(), block.start(), block.end(), block.isHeading()))
                .toList();
    }

    // 편집기 JSON의 문단 · 제목을 순서대로 꺼내 위치를 매김 (마크다운 제목은 # 을 뗀 글로)
    private static List<Block> blocks(JsonNode doc) {
        Set<Integer> tables = new HashSet<>();
        Set<Integer> excluded = new HashSet<>();
        for (JsonNode item : doc.path("attrs").path(ExtractionChecks.DOC_ATTR)) {
            int index = item.path("index").asInt(-1);
            if ("TABLE".equals(item.path("kind").asString(""))) {
                tables.add(index);
            }
            if (ExtractionChecks.Status.EXCLUDED.name().equals(item.path("status").asString(""))) {
                excluded.add(index);
            }
        }
        List<Block> blocks = new ArrayList<>();
        int offset = 0;
        int nodeIndex = -1;
        for (JsonNode node : doc.path("content")) {
            nodeIndex++;
            String text = text(node).strip();
            if (text.isEmpty()) {
                continue;
            }
            int level = "heading".equals(node.path("type").asString(""))
                    ? Math.max(1, node.path("attrs").path("level").asInt(1))
                    : headingLevel(text);
            if (level > 0) {
                text = stripMarkdown(text);
            }
            if (!blocks.isEmpty()) {
                offset++; // 블록 사이 줄바꿈
            }
            JsonNode checkNode = node.path("attrs").path(ExtractionChecks.BLOCK_ATTR);
            Integer check = checkNode.isNumber() ? checkNode.asInt() : null;
            blocks.add(new Block(nodeIndex, text, offset, offset + text.length(), level, check,
                    check != null && tables.contains(check), check != null && excluded.contains(check)));
            offset += text.length();
        }
        return blocks;
    }

    private static String text(JsonNode node) {
        if (node.has("text")) {
            return node.path("text").asString("");
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode child : node.path("content")) {
            text.append(text(child));
        }
        return text.toString();
    }

    /**
     * 제목이면 단계(1부터), 아니면 0. 짧고 문장으로 끝나지 않는 번호 · 장 · 로마 숫자 줄만 제목으로 봄
     */
    static int headingLevel(String line) {
        Matcher markdown = MARKDOWN_HEADING.matcher(line);
        if (markdown.matches()) {
            return markdown.group(1).length();
        }
        if (line.length() > HEADING_MAX_LENGTH || HEADING_SENTENCE_END.matcher(line).find()) {
            return 0;
        }
        Matcher numbered = NUMBERED_HEADING.matcher(line);
        if (numbered.matches()) {
            return numbered.group(1).split("\\.").length;
        }
        Matcher chapter = CHAPTER_HEADING.matcher(line);
        if (chapter.matches()) {
            return "장".equals(chapter.group(1)) ? 1 : 2;
        }
        return ROMAN_HEADING.matcher(line).matches() ? 1 : 0;
    }

    private static String stripMarkdown(String text) {
        Matcher markdown = MARKDOWN_HEADING.matcher(text);
        return markdown.matches() ? markdown.group(2).strip() : text;
    }

    /**
     * 제목이 나올 때마다 새 섹션. 경로는 "문서 제목 > 1. 개요 > 1.1 목표".
     * 분석에서 뺀 문단(blocks에 없고 all에만 있음)을 건너뛴 뒤는 같은 경로의 새 섹션으로 시작 (조각이 뺀 글을 감싸지 않게)
     */
    private static List<Section> sections(List<Block> blocks, List<Block> all, String documentTitle) {
        Set<Integer> skippedBefore = new HashSet<>();
        Block previous = null;
        for (Block block : all) {
            if (block.excluded()) {
                previous = block;
                continue;
            }
            if (previous != null && previous.excluded()) {
                skippedBefore.add(block.nodeIndex());
            }
            previous = block;
        }
        List<Section> sections = new ArrayList<>();
        Deque<Block> headings = new ArrayDeque<>();
        Section current = null;
        for (Block block : blocks) {
            boolean afterExcluded = skippedBefore.contains(block.nodeIndex());
            if (block.isHeading()) {
                while (!headings.isEmpty() && headings.peekLast().headingLevel() >= block.headingLevel()) {
                    headings.removeLast();
                }
                headings.addLast(block);
                current = new Section(path(documentTitle, headings), path(documentTitle, List.of(headings.getFirst())),
                        headings.getFirst().text(), new ArrayList<>(), afterExcluded);
                sections.add(current);
            } else if (current == null) {
                // 첫 제목 전의 글 (표지 · 머리말)
                current = new Section(documentTitle, documentTitle, null, new ArrayList<>(), afterExcluded);
                sections.add(current);
            } else if (afterExcluded) {
                current = new Section(current.path(), current.topPath(), current.topTitle(), new ArrayList<>(), true);
                sections.add(current);
            }
            current.blocks().add(block);
        }
        return sections;
    }

    private static String path(String documentTitle, Iterable<Block> headings) {
        StringBuilder path = new StringBuilder(documentTitle);
        for (Block heading : headings) {
            path.append(PATH_SEPARATOR).append(heading.text());
        }
        return path.length() > MAX_PATH_LENGTH ? path.substring(0, MAX_PATH_LENGTH) : path.toString();
    }

    /**
     * 섹션마다 조각 하나. 같은 최상위 섹션 안의 짧은 섹션은 한도까지 이어 붙이고, 긴 섹션은 문단 경계에서 나눔
     */
    private static List<Chunk> chunks(List<Section> sections, String plainText) {
        List<Chunk> chunks = new ArrayList<>();
        List<Section> pending = new ArrayList<>();
        for (Section section : sections) {
            if (section.length() > CHUNK_LIMIT) {
                flush(pending, plainText, chunks);
                splitLong(section, plainText, chunks);
                continue;
            }
            boolean fits = !pending.isEmpty()
                    && !section.afterExcluded()
                    && pending.getFirst().topPath().equals(section.topPath())
                    && section.end() - pending.getFirst().start() <= CHUNK_LIMIT;
            if (!pending.isEmpty() && !fits) {
                flush(pending, plainText, chunks);
            }
            pending.add(section);
        }
        flush(pending, plainText, chunks);
        return chunks;
    }

    private static void flush(List<Section> pending, String plainText, List<Chunk> chunks) {
        if (pending.isEmpty()) {
            return;
        }
        String path = pending.size() == 1 ? pending.getFirst().path() : pending.getFirst().topPath();
        List<Block> blocks = pending.stream().flatMap(section -> section.blocks().stream()).toList();
        chunks.add(chunk(path, blocks, plainText));
        pending.clear();
    }

    private static void splitLong(Section section, String plainText, List<Chunk> chunks) {
        List<Block> part = new ArrayList<>();
        for (Block block : section.blocks()) {
            if (!part.isEmpty() && block.end() - part.getFirst().start() > CHUNK_LIMIT) {
                chunks.add(chunk(section.path(), part, plainText));
                part = new ArrayList<>();
            }
            part.add(block);
        }
        if (!part.isEmpty()) {
            chunks.add(chunk(section.path(), part, plainText));
        }
    }

    private static Chunk chunk(String path, List<Block> blocks, String plainText) {
        int start = blocks.getFirst().start();
        int end = blocks.getLast().end();
        return new Chunk(path, plainText.substring(start, end), start, end, sentences(blocks, plainText));
    }

    /**
     * 제목을 뺀 본문을 문장으로 나눔. PDF는 한 문장이 여러 줄에 걸치므로 줄바꿈은
     * 앞 줄이 문장 끝으로 끝났거나 다음 줄이 목록 항목으로 시작할 때만 문장 경계로 봄
     */
    private static List<Sentence> sentences(List<Block> blocks, String plainText) {
        List<Sentence> sentences = new ArrayList<>();
        int start = -1;
        int end = -1;
        for (Block block : blocks) {
            if (block.isHeading()) {
                start = addSentence(sentences, plainText, start, end);
                continue;
            }
            if (start >= 0 && (block.tableRow() || endsSentence(plainText, end) || LIST_ITEM.matcher(block.text()).find())) {
                start = addSentence(sentences, plainText, start, end);
            }
            // 한 줄 안의 문장 경계
            int lineStart = block.start();
            String line = block.text();
            for (int i = 0; i < line.length(); i++) {
                if (start < 0) {
                    start = lineStart + i;
                }
                char c = line.charAt(i);
                boolean boundary = (c == '.' || c == '!' || c == '?' || c == '。')
                        && i + 1 < line.length() && Character.isWhitespace(line.charAt(i + 1));
                if (boundary) {
                    start = addSentence(sentences, plainText, start, lineStart + i + 1);
                }
            }
            end = block.end();
            // 표의 행은 마침표가 없어도 줄마다 한 문장
            if (block.tableRow()) {
                start = addSentence(sentences, plainText, start, end);
            }
        }
        addSentence(sentences, plainText, start, end);
        return sentences;
    }

    private static boolean endsSentence(String plainText, int end) {
        return end > 0 && LINE_SENTENCE_END.matcher(plainText.substring(Math.max(0, end - 3), end)).find();
    }

    // 문장을 추가하고 다음 문장 시작을 비움(-1). 줄바꿈은 공백으로 바꿔 저장
    private static int addSentence(List<Sentence> sentences, String plainText, int start, int end) {
        if (start < 0 || end <= start) {
            return -1;
        }
        String raw = plainText.substring(start, end);
        int lead = raw.length() - raw.stripLeading().length();
        String text = raw.strip().replaceAll("\\s*\\n\\s*", " ");
        if (text.length() >= 2) {
            int trimmedStart = start + lead;
            sentences.add(new Sentence(text, trimmedStart, trimmedStart + raw.strip().length()));
        }
        return -1;
    }
}
