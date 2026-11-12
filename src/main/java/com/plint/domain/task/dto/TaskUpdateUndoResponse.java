package com.plint.domain.task.dto;

/**
 * @param status 되돌린 뒤 상태 (보통 PENDING, 앞서 적용한 항목이 남아 있으면 PARTIAL)
 */
public record TaskUpdateUndoResponse(Long batchId, String status) {
}
