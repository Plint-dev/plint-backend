package com.plint.domain.decision.dto;

/**
 * 이슈 결정 결과 (ISS-10). 수정안과 함께 승인하면 원문에 반영해 만든 작은 버전(appliedVersion, 예: v2.1)이 오고
 * 이슈는 APPLIED, 바뀐 문장으로 재검사(REVERIFY) 작업 reverifyJobId.
 * AI 첫 태스크를 만든 프로젝트면 바뀐 요구사항에 걸린 태스크 갱신안 taskUpdateBatchId (TASK_UPDATE 작업이 항목을 채움)
 *
 * @param issueStatus APPLIED (수정안 반영, 문장 그대로 승인이면 appliedVersion 없음) / APPROVED (요구사항이 안 걸린 이슈 승인) / REJECTED / HELD
 */
public record DecisionResponse(
        Long decisionId,
        String issueStatus,
        String appliedVersion,
        Long reverifyJobId,
        Long taskUpdateBatchId
) {
}
