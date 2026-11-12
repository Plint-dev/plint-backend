package com.plint.domain.task.dto;

import java.time.OffsetDateTime;

/**
 * @param status    APPLIED / PARTIAL(뺀 항목 남음)
 * @param applied   이번에 적용한 항목 수
 * @param skipped   뺀 항목 수
 * @param undoUntil 되돌릴 수 있는 시각 (적용 시각 + 5초)
 */
public record TaskUpdateApplyResponse(Long batchId, String status, TaskUpdatePendingResponse.Counts applied,
                                      int skipped, OffsetDateTime undoUntil) {
}
