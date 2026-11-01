package com.plint.domain.document.dto;

public record AnalyzeRequest(
        Boolean force // 추출 확인 항목이 남아도 시작
) {
}
