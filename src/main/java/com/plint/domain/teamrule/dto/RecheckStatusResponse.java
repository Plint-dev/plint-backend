package com.plint.domain.teamrule.dto;

/**
 * 팀 규칙 재검사 작업 상태
 *
 * @param jobId        AI 작업 ID (RULE_RECHECK)
 * @param projectId    검사한 프로젝트
 * @param ruleId       검사한 규칙
 * @param status       QUEUED / RUNNING / DONE / FAILED
 * @param errorMessage 실패 이유 (실패일 때만)
 * @param issueCount   이 작업이 만든 위반 이슈 수
 */
public record RecheckStatusResponse(Long jobId, Long projectId, Long ruleId, String status, String errorMessage,
                                    int issueCount) {
}
