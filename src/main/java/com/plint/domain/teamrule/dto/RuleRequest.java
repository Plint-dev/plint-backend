package com.plint.domain.teamrule.dto;

import java.util.List;

/**
 * 팀 규칙 추가 (RULE-02) · 수정 (RULE-03). 수정은 보낸 칸만 바뀜
 *
 * @param content     규칙 문장 (300자 이하)
 * @param category    TEAM(추가 시 기본) / LEGAL
 * @param active      검사에 쓸지 (수정에서만)
 * @param allProjects 팀의 모든 프로젝트에 적용할지 (추가 시 기본 true). false면 projectIds 필수
 * @param projectIds  적용할 프로젝트 (같은 팀 · 삭제 안 된 프로젝트). allProjects가 false일 때만 씀
 */
public record RuleRequest(String content, String category, Boolean active, Boolean allProjects,
                          List<Long> projectIds) {
}
