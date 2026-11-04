package com.plint.domain.decision.dto;

/**
 * 이슈 결정 결과 (ISS-10). 원문 반영 · 재검증 · 태스크 갱신안은 아직 없어 appliedVersion · reverifyJobId ·
 * taskUpdateBatchId는 늘 null
 *
 * @param issueStatus APPROVED / REJECTED / HELD
 */
public record DecisionResponse(
        Long decisionId,
        String issueStatus,
        String appliedVersion,
        Long reverifyJobId,
        Long taskUpdateBatchId
) {
}
