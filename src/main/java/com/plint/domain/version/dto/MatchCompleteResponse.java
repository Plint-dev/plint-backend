package com.plint.domain.version.dto;

import com.plint.domain.ai.entity.AiJobKind;

/**
 * @param jobId             재검사(REVERIFY) 작업
 * @param closedIssues      REQ_REPLACED · REQ_DELETED로 닫힌 이슈 수
 * @param taskUpdateBatchId 바뀐 요구사항으로 생긴 태스크 갱신안 (AI 첫 태스크 전이거나 바뀐 요구사항이 없으면 null)
 */
public record MatchCompleteResponse(Long jobId, AiJobKind kind, int closedIssues, Long taskUpdateBatchId) {
}
