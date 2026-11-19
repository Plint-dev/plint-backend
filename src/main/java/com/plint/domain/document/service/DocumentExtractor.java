package com.plint.domain.document.service;

import java.io.IOException;
import java.io.UncheckedIOException;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.entity.DocumentSource;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.pdf.PdfLayout;
import com.plint.infra.pdf.PdfTextExtractor;

/**
 * 올린 PDF 또는 붙여넣은 글에서 원문(편집기 JSON)과 추출 확인 항목을 만듦 (DOC-01 · 06 공통)
 */
@Component
@RequiredArgsConstructor
public class DocumentExtractor {

    private final PdfTextExtractor pdfTextExtractor;
    private final ObjectMapper objectMapper;

    /**
     * @param pdf          PDF면 원본 바이트 (붙여넣은 글이면 null)
     * @param checks       확인할 표 · 2단 위치 수 (붙여넣은 글은 표가 풀린 것으로 보이는 구간 수)
     */
    public record Extraction(DocumentSource source, String fileName, byte[] pdf, String content, int checks) {
    }

    /**
     * PDF 파일과 붙여넣은 글 중 하나만
     */
    public Extraction extract(MultipartFile file, String text) {
        boolean hasFile = file != null && !file.isEmpty();
        boolean hasText = text != null && !text.isBlank();
        if (hasFile == hasText) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "PDF 파일과 붙여넣은 글 중 하나만 보내 주세요.");
        }
        if (hasText) {
            EditorContent.Content content = EditorContent.fromText(text, objectMapper);
            return new Extraction(DocumentSource.PASTE, null, null, content.json(), content.checks());
        }
        byte[] pdf = bytes(file);
        PdfLayout.Result result = pdfTextExtractor.extract(pdf);
        return new Extraction(DocumentSource.UPLOAD, fileName(file), pdf, EditorContent.fromPdf(result, objectMapper),
                result.checks().size());
    }

    // 원래 파일 이름 (DB 칸 255자)
    private static String fileName(MultipartFile file) {
        String original = file.getOriginalFilename();
        if (original == null || original.isBlank()) {
            return "document.pdf";
        }
        String base = original.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        return base.length() > 255 ? base.substring(base.length() - 255) : base;
    }

    private static byte[] bytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
