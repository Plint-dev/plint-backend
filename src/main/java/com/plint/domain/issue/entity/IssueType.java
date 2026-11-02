package com.plint.domain.issue.entity;

import java.util.Collection;

/**
 * 이슈 타입 (issues.issue_type). 이슈마다 하나
 */
public enum IssueType {
    PLANNING,
    POLICY,
    DESIGN,
    DEV,
    QA;

    /**
     * 걸린 요구사항 분야로 AI 이슈 타입을 정함: 정책 > 화면 · UX(디자인) > 기술(개발) > 없으면 기획
     */
    public static IssueType fromFields(Collection<String> fields) {
        if (fields.contains("POLICY")) {
            return POLICY;
        }
        if (fields.contains("UX")) {
            return DESIGN;
        }
        if (fields.contains("TECH")) {
            return DEV;
        }
        return PLANNING;
    }

    /**
     * 기획 · 정책 · 디자인은 기획자가, 개발 · QA는 개발자가 결정
     */
    public boolean decidedByPlanner() {
        return this == PLANNING || this == POLICY || this == DESIGN;
    }
}
