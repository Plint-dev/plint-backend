package com.plint.domain.version.dto;

import com.plint.domain.ai.entity.AiJobKind;

/**
 * @param jobId             재검사(REVERIFY) 작업
 * @param closedIssues      REQ_REPLACED로 닫힌 이슈 수
 * @param taskUpdateBatchId 바뀐 요구사항으로 생긴 태스크 갱신안 (태스크 기능 전이라 늘 null)
 */
public record MatchCompleteResponse(Long jobId, AiJobKind kind, int closedIssues, Long taskUpdateBatchId) {
}
