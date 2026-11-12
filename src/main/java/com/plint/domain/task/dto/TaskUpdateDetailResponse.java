package com.plint.domain.task.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * @param status          PENDING / PARTIAL(뺀 항목 남음) / APPLIED
 * @param remainingChecks 아직 처리를 고르지 않은 확인 항목 수 (뺀 항목 제외)
 */
public record TaskUpdateDetailResponse(Long batchId, String status, String trigger, String version,
                                       int remainingChecks, List<Review> needsReview, List<AutoGroup> auto) {

    /**
     * @param reviewKind   IN_PROGRESS / DONE_IMPACT / NO_ASSIGNEE / SCHEDULE_CONFLICT
     * @param change       ADD / MODIFY / DELETE
     * @param task         MODIFY · DELETE 대상 (ADD면 null)
     * @param proposed     바꿀 값 (title · description · role · assigneeId · startDate · endDate · reason 등)
     * @param conflictWith SCHEDULE_CONFLICT일 때 겹치는 태스크
     * @param postponeTo   SCHEDULE_CONFLICT일 때 미루면 들어갈 기간
     * @param action       고른 처리 (아직 안 골랐으면 null)
     * @param status       PENDING / SKIPPED(이번에 뺌) / APPLIED
     */
    public record Review(Long itemId, String reviewKind, String change, Requirement requirement, Task task,
                         Map<String, Object> proposed, Conflict conflictWith, Period postponeTo, String action,
                         String status) {
    }

    public record AutoGroup(Requirement requirement, List<AutoItem> items) {
    }

    /**
     * @param task   MODIFY · DELETE 대상 번호 (ADD면 null)
     * @param before 바꾸기 전 제목 (ADD면 null)
     * @param after  바꾼 뒤 제목 (DELETE면 null)
     */
    public record AutoItem(Long itemId, String change, String task, String before, String after,
                           Map<String, Object> proposed, String status) {
    }

    public record Requirement(Long requirementId, String label, String text) {
    }

    public record Task(Long taskId, String label, String title, String status, TaskPerson assignee) {
    }

    public record Conflict(Long taskId, String label, String title, LocalDate from, LocalDate to) {
    }

    public record Period(LocalDate from, LocalDate to) {
    }
}
