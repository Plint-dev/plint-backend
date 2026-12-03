package com.plint.domain.issue.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 이슈 상세 (ISS-03). AI 참고 선택지는 따로 (ISS-05)
 *
 * @param closeReason  종료된 이유 RULE_CHANGED / REQ_REPLACED / REQ_DELETED / RESOLVED (종료 전 null)
 * @param requester    올린 사람 (AI 이슈는 null)
 * @param quote        원문에서 고른 문장 (없으면 null)
 * @param blockedTasks 이 이슈 결정을 기다리는 태스크 (결정 후엔 빈 목록)
 * @param myRequest    나에게 온 의견 요청 (없으면 null)
 * @param decision     결정 내용 (결정 전 null)
 */
public record IssueDetailResponse(
        Long issueId,
        String label,
        String title,
        String detectType,
        String severity,
        String issueType,
        String status,
        String closeReason,
        String summary,
        String description,
        List<Requirement> requirements,
        Opinions opinions,
        IssuePerson assignee,
        IssuePerson requester,
        String source,
        LocalDate deadline,
        Quote quote,
        List<String> blockedTasks,
        MyRequest myRequest,
        Decision decision,
        Permissions permissions
) {

    public record Requirement(Long requirementId, String label, String text) {
    }

    /**
     * @param answered  답한 수
     * @param requested 요청한 수
     * @param items     답한 의견
     * @param requests  보낸 의견 요청 (보낸 순)
     */
    public record Opinions(int answered, int requested, List<OpinionItem> items, List<OpinionRequest> requests) {
    }

    /**
     * @param deadline    답할 기한 (없으면 null)
     * @param requestedAt 보낸 때
     * @param recipients  받은 사람
     */
    public record OpinionRequest(Long opinionRequestId, String requestedBy, String content, LocalDate deadline,
                                 OffsetDateTime requestedAt, List<Recipient> recipients) {
    }

    public record Recipient(Long userId, String name, List<String> jobs, boolean answered) {
    }

    /**
     * @param opinionRequestId 어느 요청에 대한 답인지 (requests[].opinionRequestId)
     * @param editedAt         고친 시각 (고친 적 없으면 null)
     * @param editable         내 의견이고 아직 결정 전
     */
    public record OpinionItem(Long opinionId, Long opinionRequestId, String name, List<String> jobs, String body,
                              OffsetDateTime answeredAt, OffsetDateTime editedAt, boolean editable) {
    }

    public record Quote(Long versionId, int start, int end, String text, String proposedText) {
    }

    public record MyRequest(Long opinionRequestId, String requestedBy, String content, LocalDate deadline,
                            boolean answered) {
    }

    /**
     * @param appliedVersion 수정안을 반영한 작은 버전 (v2.1). 문장 그대로 승인 · 반려 · 보류면 null
     * @param option         고른 참고 선택지. 안 골랐으면 null
     * @param changes        바꾼 문장. 문장 그대로 승인 · 반려 · 보류면 빈 목록
     */
    public record Decision(String result, String reason, OffsetDateTime decidedAt, String decidedBy,
                           String appliedVersion, DecisionOption option, List<DecisionChange> changes) {
    }

    /**
     * @param label A · B
     */
    public record DecisionOption(String label, String title) {
    }

    /**
     * @param label R-12
     */
    public record DecisionChange(String label, String beforeText, String afterText) {
    }

    /**
     * @param canDecide 요구사항이 걸린 이슈는 관리자 기획자만, 그 밖은 관리자
     */
    public record Permissions(boolean canDecide, boolean canRequestOpinion, boolean canWriteOpinion) {
    }
}
