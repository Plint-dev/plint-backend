package com.plint.domain.ai.entity;

public enum AiJobKind {
    DOC_ANALYZE, // 기획서 분석 (나누기 → 요구사항 추출 → 충돌 탐지)
    REVERIFY,
    VERSION_MATCH,
    ISSUE_OPTIONS,
    PRECHECK,
    TASK_GENERATE,
    TASK_UPDATE,
    FEEDBACK_CLASSIFY,
    RULE_RECHECK
}
