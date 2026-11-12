package com.plint.domain.task.dto;

/**
 * @param blocked 연결 요구사항에 결정 대기 이슈가 있는지
 */
public record TaskCreateResponse(Long taskId, String label, boolean blocked) {
}
