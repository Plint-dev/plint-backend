package com.plint.domain.document.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 붙여넣은 글에서 표가 줄글로 풀린 구간을 찾아 한 줄에 한 행으로 합침 (AI 없이).
 * - 키-값 풀림: [짧은 줄(키), 값 줄] 쌍이 3쌍 이상 이어짐 (항목/내용 같은 머리글로 시작하면 2쌍) → "키: 값"
 * - 구분자: 탭 · 공백 2칸 이상으로 같은 칸 수(2칸 이상)로 나뉘는 줄이 2줄 이상 → 칸을 " | "로 이음
 * 사람이 확인하는 항목이라 놓치지 않는 것보다 오탐을 줄이는 쪽으로 잡음
 */
public final class PastedTable {

    static final int KEY_MAX_LENGTH = 20;
    static final int MIN_PAIRS = 3;
    static final int MIN_PAIRS_WITH_HEADER = 2;
    static final int MAX_LINES = 40;
    static final int MIN_DELIMITED_ROWS = 2;
    private static final double MIN_DISTINCT_KEYS = 0.8;
    // 값 줄이 대부분 문장이면 "소제목 + 문단" 글로 봄 (머리글이 있으면 표)
    private static final double MAX_SENTENCE_VALUES = 0.7;
    private static final String CELL_SEPARATOR = " | ";

    private static final Set<String> HEADER_WORDS = Set.of("항목", "구분", "내용", "설명", "값", "이름", "비고", "분류",
            "key", "value", "item", "description");
    // 값 줄이 문장으로 끝났는지 / 키 줄이 문장인지 ("게임" · "개요"처럼 음 · 임 · 요로 끝나는 명사는 키일 수 있음)
    private static final Pattern SENTENCE_END = Pattern.compile("(다|함|됨|음|임|요)$|[.!?。]$");
    private static final Pattern KEY_SENTENCE_END = Pattern.compile("(다|함|됨)$|[.!?。]$");
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^#{1,6}\\s");
    private static final Pattern LIST_ITEM = Pattern.compile("^([-•·*○●▪◦]|\\d+[.)]|[가-힣][.)]|\\(\\d+\\))\\s");
    private static final Pattern DELIMITER = Pattern.compile("\\t+| {2,}");
    private static final Pattern HAS_DIGIT = Pattern.compile("\\d");

    private PastedTable() {
    }

    /**
     * @param table 표 구간 번호 (0부터, 표가 아니면 null)
     */
    public record Line(String text, Integer table) {
    }

    /**
     * @param original 합치기 전 원래 줄들 (줄바꿈으로 이음)
     */
    public record Table(String original) {
    }

    public record Result(List<Line> lines, List<Table> tables) {
    }

    public static Result detect(String text) {
        List<String> raw = text.lines().map(String::strip).toList();
        List<Line> lines = new ArrayList<>();
        List<Table> tables = new ArrayList<>();
        int i = 0;
        while (i < raw.size()) {
            int delimited = delimitedEnd(raw, i);
            if (delimited - i >= MIN_DELIMITED_ROWS) {
                int end = Math.min(delimited, i + MAX_LINES);
                int index = tables.size();
                for (int row = i; row < end; row++) {
                    lines.add(new Line(String.join(CELL_SEPARATOR, cells(raw.get(row))), index));
                }
                tables.add(new Table(String.join("\n", raw.subList(i, end))));
                i = end;
                continue;
            }
            int pairsEnd = keyValueEnd(raw, i);
            if (pairsEnd > i) {
                int index = tables.size();
                int from = header(raw, i) ? i + 2 : i;
                for (int row = from; row + 1 < pairsEnd; row += 2) {
                    lines.add(new Line(key(raw.get(row)) + ": " + raw.get(row + 1), index));
                }
                tables.add(new Table(String.join("\n", raw.subList(i, pairsEnd))));
                i = pairsEnd;
                continue;
            }
            lines.add(new Line(raw.get(i), null));
            i++;
        }
        return new Result(lines, tables);
    }

    // 탭 · 공백 2칸 이상으로 같은 칸 수(2칸 이상)로 나뉘는 줄이 이어진 끝 (표가 아니면 start)
    private static int delimitedEnd(List<String> raw, int start) {
        int count = cells(raw.get(start)).size();
        if (count < 2 || LIST_ITEM.matcher(raw.get(start)).find()) {
            return start;
        }
        int end = start;
        while (end < raw.size() && cells(raw.get(end)).size() == count) {
            end++;
        }
        return end;
    }

    private static List<String> cells(String line) {
        if (line.isEmpty()) {
            return List.of();
        }
        return List.of(DELIMITER.split(line));
    }

    /**
     * start에서 시작하는 키-값 풀림 구간의 끝 (줄 번호, 표가 아니면 start). 최대 MAX_LINES줄
     */
    private static int keyValueEnd(List<String> raw, int start) {
        boolean header = header(raw, start);
        int row = header ? start + 2 : start;
        List<String> keys = new ArrayList<>();
        List<String> values = new ArrayList<>();
        while (row + 1 < raw.size() && row + 2 - start <= MAX_LINES
                && isKey(raw.get(row)) && isValue(raw.get(row + 1))) {
            keys.add(key(raw.get(row)));
            values.add(raw.get(row + 1));
            row += 2;
        }
        int pairs = keys.size();
        if (pairs < (header ? MIN_PAIRS_WITH_HEADER : MIN_PAIRS)) {
            return start;
        }
        // 같은 키가 되풀이되면 표보다 반복 목록
        if (new HashSet<>(keys).size() < pairs * MIN_DISTINCT_KEYS) {
            return start;
        }
        if (!header) {
            long sentences = values.stream().filter(value -> SENTENCE_END.matcher(value).find()).count();
            if (sentences > pairs * MAX_SENTENCE_VALUES) {
                return start;
            }
            // 값도 전부 짧은 낱말이면 (메뉴 · 태그 나열) 표로 보지 않음: 숫자 · 긴 값이 하나는 있어야 함
            boolean tableLike = values.stream()
                    .anyMatch(value -> value.length() > KEY_MAX_LENGTH || HAS_DIGIT.matcher(value).find());
            if (!tableLike) {
                return start;
            }
        }
        return row;
    }

    // "항목 / 내용"처럼 머리글 낱말 두 줄로 시작
    private static boolean header(List<String> raw, int start) {
        return start + 1 < raw.size()
                && HEADER_WORDS.contains(raw.get(start).toLowerCase(Locale.ROOT))
                && HEADER_WORDS.contains(raw.get(start + 1).toLowerCase(Locale.ROOT));
    }

    // 짧고, 문장 · 목록 · 제목이 아니며, 그 자체로 칸이 나뉘지 않는 줄
    private static boolean isKey(String line) {
        String key = key(line);
        return !key.isEmpty()
                && key.length() <= KEY_MAX_LENGTH
                && !KEY_SENTENCE_END.matcher(key).find()
                && !LIST_ITEM.matcher(line).find()
                && DocumentSegmenter.headingLevel(line) == 0
                && cells(line).size() == 1;
    }

    // 값은 "1.0 2026-10-22"처럼 번호 제목 모양일 수 있어 마크다운 제목만 뺌
    private static boolean isValue(String line) {
        return !line.isEmpty() && !MARKDOWN_HEADING.matcher(line).find();
    }

    // 끝의 쌍점은 뗌 ("버전:" → "버전")
    private static String key(String line) {
        return line.endsWith(":") ? line.substring(0, line.length() - 1).strip() : line;
    }
}
