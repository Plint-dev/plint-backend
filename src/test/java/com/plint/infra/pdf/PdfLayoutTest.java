package com.plint.infra.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.plint.infra.pdf.PdfLayout.Block;
import com.plint.infra.pdf.PdfLayout.Cell;
import com.plint.infra.pdf.PdfLayout.Kind;
import com.plint.infra.pdf.PdfLayout.Line;
import com.plint.infra.pdf.PdfLayout.Page;
import com.plint.infra.pdf.PdfLayout.Result;

class PdfLayoutTest {

    private static final float WIDTH = 600;

    @Test
    void 세_칸_이상인_줄이_두_줄_이상_이어지면_표로_보고_칸을_이어_쓴다() {
        Result result = PdfLayout.analyze(List.of(new Page(1, WIDTH, List.of(
                line("요금제 안내"),
                line(cell("요금", 50), cell("기본", 200), cell("프로", 350)),
                line(cell("월 가격", 50), cell("9,900원", 200), cell("19,900원", 350)),
                line("부가세 별도")))));

        assertThat(result.checks()).singleElement().satisfies(check -> {
            assertThat(check.index()).isEqualTo(1);
            assertThat(check.kind()).isEqualTo(Kind.TABLE);
            assertThat(check.originalPage()).isEqualTo(1);
        });
        assertThat(result.blocks()).containsExactly(
                new Block("요금제 안내", null),
                new Block("요금 | 기본 | 프로", 1),
                new Block("월 가격 | 9,900원 | 19,900원", 1),
                new Block("부가세 별도", null));
    }

    @Test
    void 세_칸인_줄이_한_줄뿐이면_표가_아니다() {
        Result result = PdfLayout.analyze(List.of(new Page(1, WIDTH, List.of(
                line(cell("이름", 50), cell("전화", 200), cell("주소", 350)),
                line("본문 한 줄")))));

        assertThat(result.checks()).isEmpty();
        assertThat(result.blocks()).extracting(Block::text).containsExactly("이름 전화 주소", "본문 한 줄");
    }

    @Test
    void 왼쪽_칸이_짧은_이름인_두_칸_줄이_두_줄_이상이면_표로_본다() {
        Result result = PdfLayout.analyze(List.of(new Page(1, WIDTH, List.of(
                line("문서 정보"),
                line(cell("버전", 50, 100), cell("1.3", 150, 200)),
                line(cell("기준 플랫폼", 50, 120), cell("모바일(iOS·Android) 앱 우선", 150, 400)),
                line("본문")))));

        assertThat(result.checks()).singleElement().extracting(PdfLayout.Check::kind).isEqualTo(Kind.TABLE);
        assertThat(result.blocks()).containsExactly(
                new Block("문서 정보", null),
                new Block("버전 | 1.3", 1),
                new Block("기준 플랫폼 | 모바일(iOS·Android) 앱 우선", 1),
                new Block("본문", null));
    }

    @Test
    void 두_칸_줄이_한_줄뿐이거나_왼쪽_칸이_문장이면_표가_아니다() {
        Result single = PdfLayout.analyze(List.of(new Page(1, WIDTH, List.of(
                line(cell("버전", 50, 100), cell("1.3", 150, 200)),
                line("본문")))));
        assertThat(single.checks()).isEmpty();

        Result sentences = PdfLayout.analyze(List.of(new Page(1, WIDTH, List.of(
                line(cell("주문은 픽업 2시간 전까지 취소할 수 있다.", 50, 250), cell("3", 500, 510)),
                line(cell("취소하면 전액을 환불한다.", 50, 250), cell("4", 500, 510))))));
        assertThat(sentences.checks()).isEmpty();
    }

    @Test
    void 가운데에_빈_띠가_있는_줄이_많으면_2단으로_보고_왼쪽_단부터_읽는다() {
        List<Line> lines = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            lines.add(line(cell("왼쪽 " + i, 50, 270), cell("오른쪽 " + i, 330, 550)));
        }
        Result result = PdfLayout.analyze(List.of(new Page(2, WIDTH, lines)));

        assertThat(result.checks()).singleElement().satisfies(check -> {
            assertThat(check.kind()).isEqualTo(Kind.TWO_COLUMN);
            assertThat(check.originalPage()).isEqualTo(2);
        });
        assertThat(result.blocks()).extracting(Block::text).containsExactly(
                "왼쪽 1", "왼쪽 2", "왼쪽 3", "왼쪽 4", "왼쪽 5", "오른쪽 1", "오른쪽 2", "오른쪽 3", "오른쪽 4", "오른쪽 5");
        assertThat(result.blocks()).extracting(Block::check).containsOnly(1);
    }

    @Test
    void 두_칸_줄이_적으면_2단이_아니다() {
        Result result = PdfLayout.analyze(List.of(new Page(1, WIDTH, List.of(
                line(cell("항목", 50, 270), cell("설명", 330, 550)),
                line("긴 본문 줄 하나"),
                line("긴 본문 줄 둘"),
                line("긴 본문 줄 셋")))));

        assertThat(result.checks()).isEmpty();
    }

    @Test
    void 표가_대부분인_페이지는_2단으로_보지_않는다() {
        List<Line> lines = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            lines.add(line(cell("항목 " + i, 50, 150), cell("값", 280, 320), cell("비고", 450, 500)));
        }
        Result result = PdfLayout.analyze(List.of(new Page(1, WIDTH, lines)));

        assertThat(result.checks()).singleElement().extracting(PdfLayout.Check::kind).isEqualTo(Kind.TABLE);
    }

    @Test
    void 확인_항목_번호는_페이지를_넘어_이어진다() {
        Page table = new Page(1, WIDTH, List.of(
                line(cell("a", 50), cell("b", 200), cell("c", 350)),
                line(cell("d", 50), cell("e", 200), cell("f", 350))));
        Page another = new Page(2, WIDTH, List.of(
                line(cell("g", 50), cell("h", 200), cell("i", 350)),
                line(cell("j", 50), cell("k", 200), cell("l", 350))));

        Result result = PdfLayout.analyze(List.of(table, another));

        assertThat(result.checks()).extracting(PdfLayout.Check::index).containsExactly(1, 2);
        assertThat(result.checks()).extracting(PdfLayout.Check::originalPage).containsExactly(1, 2);
    }

    private static Line line(String text) {
        return new Line(List.of(new Cell(text, 50, 500)));
    }

    private static Line line(Cell... cells) {
        return new Line(List.of(cells));
    }

    private static Cell cell(String text, float start) {
        return new Cell(text, start, start + 80);
    }

    private static Cell cell(String text, float start, float end) {
        return new Cell(text, start, end);
    }
}
