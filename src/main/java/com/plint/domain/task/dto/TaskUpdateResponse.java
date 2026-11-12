package com.plint.domain.task.dto;

import java.time.LocalDate;

/**
 * @param label           상위 태스크를 바꾸면 번호도 바뀜
 * @param periodConfirmed 기간을 보내면 확정
 */
public record TaskUpdateResponse(Long taskId, String label, String title, String status, TaskPerson assignee,
                                 String role, LocalDate startDate, LocalDate endDate, boolean periodConfirmed) {
}
