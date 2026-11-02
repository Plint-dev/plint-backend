package com.plint.domain.document.dto;

/**
 * 기획서를 올린 뒤 프론트엔드가 갈 화면
 */
public enum ProjectCreateNext {
    EXTRACTION_CHECK, // 표 · 2단 추출 확인
    ANALYZE; // 바로 AI 분석 시작

    public static ProjectCreateNext of(int extractionChecks) {
        return extractionChecks > 0 ? EXTRACTION_CHECK : ANALYZE;
    }
}
