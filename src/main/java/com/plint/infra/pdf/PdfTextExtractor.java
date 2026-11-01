package com.plint.infra.pdf;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * PDF에서 페이지별 글자를 꺼냄. 스캔본 · 암호 PDF는 거름
 */
@Component
public class PdfTextExtractor {

    private static final byte[] PDF_SIGNATURE = "%PDF-".getBytes();
    // 페이지당 평균 글자(공백 제외)가 이보다 적으면 글자가 거의 없는 스캔본으로 봄
    private static final int MIN_CHARS_PER_PAGE = 20;

    public List<String> extractPages(byte[] pdf) {
        if (!isPdf(pdf)) {
            throw new BusinessException(ErrorCode.FILE_415_NOT_PDF);
        }
        try (PDDocument document = Loader.loadPDF(pdf)) {
            if (document.isEncrypted() && !document.getCurrentAccessPermission().canExtractContent()) {
                throw new BusinessException(ErrorCode.DOC_422_PDF_ENCRYPTED);
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            List<String> pages = new ArrayList<>();
            int chars = 0;
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(document);
                pages.add(text);
                chars += text.replaceAll("\\s", "").length();
            }
            if (pages.isEmpty() || chars < pages.size() * MIN_CHARS_PER_PAGE) {
                throw new BusinessException(ErrorCode.DOC_422_PDF_NO_TEXT);
            }
            return pages;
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
}
