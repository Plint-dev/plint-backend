package com.plint.domain.task.dto;

/**
 * @param force 확인 항목이 남아도 적용 (고르지 않은 항목은 제안대로)
 */
public record TaskUpdateApplyRequest(Boolean force) {
}
