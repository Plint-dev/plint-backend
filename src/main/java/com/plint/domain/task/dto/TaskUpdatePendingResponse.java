package com.plint.domain.task.dto;

/**
 * @param pending    적용 전 갱신안 중 가장 먼저 생긴 것 (없으면 null)
 * @param generating AI가 아직 항목을 만들고 있는 갱신안이 있음
 * @param skipped    지난번 적용 때 빼 둔 항목 (없으면 count 0, batchId null)
 */
public record TaskUpdatePendingResponse(Pending pending, boolean generating, Skipped skipped) {

    /**
     * @param trigger DECISION / NEW_VERSION / REQ_ADDED
     * @param version 갱신안을 만든 버전 (예: v2.1)
     */
    public record Pending(Long batchId, String trigger, String version, Counts counts) {
    }

    public record Counts(int add, int modify, int delete) {
    }

    public record Skipped(int count, Long batchId) {
    }
}
