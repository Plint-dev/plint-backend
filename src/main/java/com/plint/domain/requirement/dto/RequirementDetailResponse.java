package com.plint.domain.requirement.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 요구사항 상세 (REQ-02)
 *
 * @param previous     직전 문장 (바뀐 적 없으면 null)
 * @param decision     문장을 바꾼 결정 (없으면 null)
 * @param section      들어 있는 섹션 제목
 * @param position     섹션 안 위치 (원문 위치를 모르면 null)
 * @param start        원문(이 문장이 든 버전) 안 시작 위치. 원문 검토에서 이 문장으로 이동할 때 씀 (모르면 null)
 * @param end          원문 안 끝 위치 (포함하지 않음, 모르면 null)
 * @param openIssueIds 걸린 미결 이슈
 * @param change       가장 최근 변경 MODIFIED / ADDED / DELETED (첫 버전부터 그대로면 null)
 * @param changedIn    그 변경이 들어간 버전 (예: "v2", change가 null이면 null)
 */
public record RequirementDetailResponse(
        Long requirementId,
        String label,
        String text,
        Previous previous,
        Decision decision,
        String section,
        Position position,
        Integer start,
        Integer end,
        List<String> fields,
        String priority,
        boolean priorityConfirmed,
        boolean deleted,
        List<Long> openIssueIds,
        String change,
        String changedIn
) {

    /**
     * 섹션 제목 다음부터 센 문단 번호와 그 문단 안 문장 번호 (둘 다 1부터)
     */
    public record Position(int paragraph, int sentence) {
    }

    public record Previous(String version, String text) {
    }

    public record Decision(String label, LocalDate decidedAt, String reason) {
    }
}
