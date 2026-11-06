package com.plint.domain.teamrule.dto;

/**
 * 팀 규칙 추가 (RULE-02) · 수정 (RULE-03). 수정은 보낸 칸만 바뀜
 *
 * @param content  규칙 문장 (300자 이하)
 * @param category TEAM(추가 시 기본) / LEGAL
 * @param active   검사에 쓸지 (수정에서만)
 */
public record RuleRequest(String content, String category, Boolean active) {
}
