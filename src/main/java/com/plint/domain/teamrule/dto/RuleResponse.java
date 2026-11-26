package com.plint.domain.teamrule.dto;

import java.util.List;

/**
 * 팀 규칙 (RULE-01)
 *
 * @param category          TEAM(팀 규칙) / LEGAL(법 · 규제)
 * @param active            검사에 쓰는 중인지
 * @param allProjects       팀의 모든 프로젝트에 적용하는지
 * @param projects          적용 프로젝트 (allProjects면 빈 배열, 삭제한 프로젝트는 뺌, 이름순)
 * @param violationCount    이 규칙을 위반한 미결 이슈 수 (적용 프로젝트 전체)
 * @param violationIssueIds 그 이슈 ID
 */
public record RuleResponse(Long ruleId, String content, String category, boolean active, boolean allProjects,
                           List<RuleProject> projects, int violationCount, List<Long> violationIssueIds) {

    public record RuleProject(Long projectId, String name) {
    }
}
