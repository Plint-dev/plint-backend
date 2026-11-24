package com.plint.domain.decision.dto;

import java.util.List;

/**
 * 이슈 결정 (ISS-10)
 *
 * @param result   APPROVED / REJECTED / HELD
 * @param optionId 참고한 AI 선택지 (선택)
 * @param changes  수정안. 요구사항이 걸린 이슈를 승인할 때 필수, 그 밖에는 보내지 않음. 지금 문장과 같으면 문장 그대로 승인
 */
public record DecisionRequest(
        String result,
        String reason,
        Long optionId,
        List<Change> changes
) {

    public record Change(Long requirementId, String afterText) {
    }
}
