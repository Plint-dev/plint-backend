package com.plint.domain.teamrule.dto;

import java.util.List;

/**
 * 팀 규칙 (RULE-01)
 *
 * @param category          TEAM(팀 규칙) / LEGAL(법 · 규제)
 * @param active            검사에 쓰는 중인지
 * @param violationCount    이 규칙을 위반한 미결 이슈 수 (팀의 모든 프로젝트)
 * @param violationIssueIds 그 이슈 ID
 */
public record RuleResponse(Long ruleId, String content, String category, boolean active, int violationCount,
                           List<Long> violationIssueIds) {
}
