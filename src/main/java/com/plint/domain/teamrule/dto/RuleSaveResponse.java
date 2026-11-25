package com.plint.domain.teamrule.dto;

import java.util.List;

/**
 * 팀 규칙 추가 · 수정 · 삭제 결과
 *
 * @param ruleId       규칙 ID
 * @param recheckJobs  재검사 AI 작업 (RULE_RECHECK). 팀의 프로젝트마다 하나 (분석이 끝난 기획서가 있는 프로젝트만).
 *                     끄거나 지우면 재검사하지 않아 빈 배열
 * @param closedIssues 고치거나 끄거나 지워서 닫은 이 규칙의 위반 이슈 수 (RULE_CHANGED)
 */
public record RuleSaveResponse(Long ruleId, List<RecheckJob> recheckJobs, int closedIssues) {

    public record RecheckJob(Long projectId, Long jobId) {
    }
}
