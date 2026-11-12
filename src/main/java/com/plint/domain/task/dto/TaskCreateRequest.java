package com.plint.domain.task.dto;

import java.time.LocalDate;

/**
 * @param parentId 보내면 그 태스크의 세부 태스크 (요구사항은 상위 태스크를 따름)
 * @param role     담당자 직무가 여러 개면 필수
 */
public record TaskCreateRequest(String title, Long requirementId, Long parentId, Long assigneeId, String role,
                                LocalDate startDate, LocalDate endDate, String description) {
}
