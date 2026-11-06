package com.plint.domain.decision.dto;

/**
 * 이슈 결정 결과 (ISS-10). 수정안과 함께 승인하면 원문에 반영해 만든 작은 버전(appliedVersion, 예: v2.1)이 오고
 * 이슈는 APPLIED. 재검증 · 태스크 갱신안은 아직 없어 reverifyJobId · taskUpdateBatchId는 늘 null
 *
 * @param issueStatus APPLIED (수정안 반영) / APPROVED (요구사항이 안 걸린 이슈 승인) / REJECTED / HELD
 */
public record DecisionResponse(
        Long decisionId,
        String issueStatus,
        String appliedVersion,
        Long reverifyJobId,
        Long taskUpdateBatchId
) {
}
