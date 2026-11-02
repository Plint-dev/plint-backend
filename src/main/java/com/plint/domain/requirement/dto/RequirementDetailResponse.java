package com.plint.domain.requirement.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 요구사항 상세 (REQ-02)
 *
 * @param previous     직전 문장 (바뀐 적 없으면 null)
 * @param decision     문장을 바꾼 결정 (없으면 null)
 * @param section      들어 있는 섹션 제목
 * @param openIssueIds 걸린 미결 이슈
 */
public record RequirementDetailResponse(
        Long requirementId,
        String label,
        String text,
        Previous previous,
        Decision decision,
        String section,
        List<String> fields,
        String priority,
        boolean priorityConfirmed,
        boolean deleted,
        List<Long> openIssueIds
) {

    public record Previous(String version, String text) {
    }

    public record Decision(String label, LocalDate decidedAt, String reason) {
    }
}
