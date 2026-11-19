package com.plint.infra.pdf;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 글자 위치로 표 · 2단을 찾음 (AI 없이). 사람이 확인하는 용도라 조금 넉넉하게 잡음.
 * - 표: 큰 간격으로 3칸 이상 나뉜 줄이 2줄 이상 이어짐 → 칸을 " | "로 이음
 * - 2칸 표: 2칸 줄이 2줄 이상 이어지고 왼쪽 칸이 모두 짧은 이름(20자 이하, 문장 아님) → 칸을 " | "로 이음
 * - 2단: 페이지 가운데에 세로 빈 띠가 있는 줄이 많음 → 왼쪽 단 전체, 오른쪽 단 전체 순서로 다시 읽음
 */
public final class PdfLayout {

    static final int TABLE_MIN_CELLS = 3;
    static final int TABLE_MIN_ROWS = 2;
    static final int KEY_MAX_LENGTH = 20;
    // 왼쪽 칸이 문장이면 표의 이름 칸이 아님 (2단 본문 · 줄 끝 쪽 번호 등)
    private static final Pattern SENTENCE_END = Pattern.compile("(다|함|됨)$|[.!?。]$");
    static final int TWO_COLUMN_MIN_LINES = 4;
    static final double TWO_COLUMN_MIN_RATIO = 0.4;
    // 단 사이 빈 띠는 페이지 너비의 이 범위 안에 있어야 함
    private static final double GUTTER_FROM = 0.35;
    private static final double GUTTER_TO = 0.65;
    private static final String CELL_SEPARATOR = " | ";

    private PdfLayout() {
    }

    public enum Kind {
        TABLE,
        TWO_COLUMN
    }

    /**
     * 한 줄에서 큰 간격으로 나뉜 칸. 위치는 PDF 좌표(pt)
     */
    public record Cell(String text, float start, float end) {
    }

    public record Line(List<Cell> cells) {
        String text(String separator) {
            return String.join(separator, cells.stream().map(Cell::text).toList());
        }
    }

    public record Page(int number, float width, List<Line> lines) {
    }

    /**
     * @param check 확인 항목 번호 (없으면 null)
     */
    public record Block(String text, Integer check) {
    }

    public record Check(int index, Kind kind, int originalPage) {
    }

    public record Result(List<Block> blocks, List<Check> checks) {
    }

    public static Result analyze(List<Page> pages) {
        List<Block> blocks = new ArrayList<>();
        List<Check> checks = new ArrayList<>();
        for (Page page : pages) {
            Float gutter = gutter(page);
            if (gutter != null) {
                int index = checks.size() + 1;
                checks.add(new Check(index, Kind.TWO_COLUMN, page.number()));
                twoColumns(page, gutter).forEach(text -> blocks.add(new Block(text, index)));
            } else {
                tables(page, blocks, checks);
            }
        }
        return new Result(blocks, checks);
    }

    // 표: 3칸 이상인 줄이 2줄 이상, 또는 왼쪽 칸이 짧은 이름인 2칸 줄이 2줄 이상 이어진 곳
    private static void tables(Page page, List<Block> blocks, List<Check> checks) {
        List<Line> lines = page.lines();
        int i = 0;
        while (i < lines.size()) {
            int end = i;
            if (lines.get(i).cells().size() >= TABLE_MIN_CELLS) {
                while (end < lines.size() && lines.get(end).cells().size() >= TABLE_MIN_CELLS) {
                    end++;
                }
            } else {
                while (end < lines.size() && keyValue(lines.get(end))) {
                    end++;
                }
            }
            if (end - i >= TABLE_MIN_ROWS) {
                int index = checks.size() + 1;
                checks.add(new Check(index, Kind.TABLE, page.number()));
                for (int row = i; row < end; row++) {
                    blocks.add(new Block(lines.get(row).text(CELL_SEPARATOR), index));
                }
                i = end;
            } else {
                blocks.add(new Block(lines.get(i).text(" "), null));
                i++;
            }
        }
    }

    private static boolean keyValue(Line line) {
        if (line.cells().size() != 2) {
            return false;
        }
        String key = line.cells().getFirst().text();
        return !key.isEmpty() && key.length() <= KEY_MAX_LENGTH && !SENTENCE_END.matcher(key).find();
    }

    /**
     * 페이지 가운데를 지나는 빈 띠가 있는 줄이 충분히 많으면 그 띠의 가운데 x, 아니면 null
     */
    static Float gutter(Page page) {
        float from = (float) (page.width() * GUTTER_FROM);
        float to = (float) (page.width() * GUTTER_TO);
        List<Float> mids = new ArrayList<>();
        // 2단 본문 줄은 보통 왼쪽 단 · 오른쪽 단 2칸 (3칸 이상은 표로 봄)
        for (Line line : page.lines()) {
            List<Cell> cells = line.cells();
            if (cells.size() == 2) {
                float mid = (cells.get(0).end() + cells.get(1).start()) / 2;
                if (mid >= from && mid <= to) {
                    mids.add(mid);
                }
            }
        }
        if (mids.size() < TWO_COLUMN_MIN_LINES || mids.size() < page.lines().size() * TWO_COLUMN_MIN_RATIO) {
            return null;
        }
        mids.sort(Float::compare);
        return mids.get(mids.size() / 2);
    }

    // 왼쪽 단을 위에서 아래로 다 읽고 오른쪽 단을 읽음
    private static List<String> twoColumns(Page page, float gutter) {
        List<String> left = new ArrayList<>();
        List<String> right = new ArrayList<>();
        for (Line line : page.lines()) {
            List<String> l = new ArrayList<>();
            List<String> r = new ArrayList<>();
            for (Cell cell : line.cells()) {
                (cell.start() < gutter ? l : r).add(cell.text());
            }
            if (!l.isEmpty()) {
                left.add(String.join(" ", l));
            }
            if (!r.isEmpty()) {
                right.add(String.join(" ", r));
            }
        }
        left.addAll(right);
        return left;
    }
}
