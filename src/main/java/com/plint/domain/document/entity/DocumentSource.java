package com.plint.domain.document.entity;

public enum DocumentSource {
    UPLOAD, // PDF 업로드
    PASTE, // 붙여넣은 글
    DECISION, // 이슈 결정으로 생긴 버전
    MANUAL_ADD
}
