package com.plint.infra.pdf;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Component;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.pdf.PdfLayout.Cell;
import com.plint.infra.pdf.PdfLayout.Line;
import com.plint.infra.pdf.PdfLayout.Page;

/**
 * PDF에서 줄마다 글자와 위치를 꺼내 표 · 2단을 찾음. 스캔본 · 암호 PDF는 거름
 */
@Component
public class PdfTextExtractor {

    private static final byte[] PDF_SIGNATURE = "%PDF-".getBytes();
    // 페이지당 평균 글자(공백 제외)가 이보다 적으면 글자가 거의 없는 스캔본으로 봄
    private static final int MIN_CHARS_PER_PAGE = 20;

    public PdfLayout.Result extract(byte[] pdf) {
        if (!isPdf(pdf)) {
            throw new BusinessException(ErrorCode.FILE_415_NOT_PDF);
        }
        try (PDDocument document = Loader.loadPDF(pdf)) {
            if (document.isEncrypted() && !document.getCurrentAccessPermission().canExtractContent()) {
                throw new BusinessException(ErrorCode.DOC_422_PDF_ENCRYPTED);
            }
            LineCollector collector = new LineCollector();
            collector.setSortByPosition(true);
            collector.writeText(document, new StringWriter());
            List<Page> pages = collector.pages;
            int chars = pages.stream().flatMap(page -> page.lines().stream())
                    .flatMap(line -> line.cells().stream())
                    .mapToInt(cell -> cell.text().replaceAll("\\s", "").length())
                    .sum();
            if (pages.isEmpty() || chars < pages.size() * MIN_CHARS_PER_PAGE) {
                throw new BusinessException(ErrorCode.DOC_422_PDF_NO_TEXT);
            }
            return PdfLayout.analyze(pages);
        } catch (InvalidPasswordException e) {
            throw new BusinessException(ErrorCode.DOC_422_PDF_ENCRYPTED);
        } catch (IOException e) {
            // 확장자만 PDF이고 깨진 파일
            throw new BusinessException(ErrorCode.FILE_415_NOT_PDF);
        }
    }

    private static boolean isPdf(byte[] content) {
        if (content == null || content.length < PDF_SIGNATURE.length) {
            return false;
        }
        for (int i = 0; i < PDF_SIGNATURE.length; i++) {
            if (content[i] != PDF_SIGNATURE[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * PDFTextStripper가 정한 줄마다 글자 위치를 모아 칸으로 나눔
     */
    private static final class LineCollector extends PDFTextStripper {

        // 글자 사이 간격이 글자 크기(em)의 이만큼보다 크면 다른 칸 (보통 띄어쓰기는 0.25~0.35em)
        private static final float CELL_GAP_EM = 1.2f;
        // 이만큼보다 크면 띄어쓰기로 봄 (공백 글자가 없는 PDF용)
        private static final float SPACE_GAP_EM = 0.15f;

        private final List<Page> pages = new ArrayList<>();
        private List<Line> lines;
        private final List<TextPosition> current = new ArrayList<>();
        private float pageWidth;

        LineCollector() throws IOException {
            super();
        }

        @Override
        protected void startPage(PDPage page) throws IOException {
            lines = new ArrayList<>();
            current.clear();
            // 글자 좌표는 실제로 보이는 영역(CropBox) 기준
            pageWidth = page.getCropBox().getWidth();
            super.startPage(page);
        }

        @Override
        protected void writeString(String text, List<TextPosition> textPositions) throws IOException {
            current.addAll(textPositions);
            super.writeString(text, textPositions);
        }

        @Override
        protected void writeLineSeparator() throws IOException {
            flushLine();
            super.writeLineSeparator();
        }

        @Override
        protected void endPage(PDPage page) throws IOException {
            flushLine();
            pages.add(new Page(getCurrentPageNo(), pageWidth, lines));
            super.endPage(page);
        }

        private void flushLine() {
            if (current.isEmpty()) {
                return;
            }
            List<TextPosition> glyphs = new ArrayList<>(current);
            current.clear();
            glyphs.sort((a, b) -> Float.compare(a.getXDirAdj(), b.getXDirAdj()));

            List<Cell> cells = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            float cellStart = 0;
            float lastEnd = 0;
            boolean pendingSpace = false;
            for (TextPosition glyph : glyphs) {
                String unicode = glyph.getUnicode().replace("\0", "");
                if (unicode.isBlank()) {
                    pendingSpace = !text.isEmpty();
                    continue;
                }
                float em = em(glyph);
                float x = glyph.getXDirAdj();
                if (!text.isEmpty()) {
                    float gap = x - lastEnd;
                    if (gap > em * CELL_GAP_EM) {
                        cells.add(new Cell(text.toString().strip(), cellStart, lastEnd));
                        text.setLength(0);
                    } else if (pendingSpace || gap > em * SPACE_GAP_EM) {
                        text.append(' ');
                    }
                }
                if (text.isEmpty()) {
                    cellStart = x;
                }
                text.append(unicode);
                lastEnd = Math.max(lastEnd, x + glyph.getWidthDirAdj());
                pendingSpace = false;
            }
            if (!text.isEmpty()) {
                cells.add(new Cell(text.toString().strip(), cellStart, lastEnd));
            }
            if (!cells.isEmpty()) {
                lines.add(new Line(cells));
            }
        }

        // 글자 크기(pt). 글꼴 크기를 1로 두고 행렬로 키우는 PDF도 있어 높이로도 어림
        private static float em(TextPosition glyph) {
            float size = glyph.getFontSizeInPt();
            return size > 1 ? size : Math.max(glyph.getHeightDir() / 0.7f, 1);
        }
    }
}
