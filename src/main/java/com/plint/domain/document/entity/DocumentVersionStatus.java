package com.plint.domain.document.entity;

public enum DocumentVersionStatus {
    EXTRACTED, // 글자 추출 끝 → 분석 시작 가능
    CHECKING, // 표 · 2단 등 추출 확인 필요
    ANALYZING,
    MATCHING,
    READY,
    FAILED
}
