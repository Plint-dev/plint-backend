package com.plint.domain.document.dto;

import java.util.List;

/**
 * 원문 검토 화면 위에 표시할 것 (DOC-10). 원문 내용은 버전 원문 조회(DOC-04)로
 */
public record ReviewResponse(
        List<Mark> marks,
        List<QuoteMark> quoteMarks,
        List<MissingNote> missingNotes,
        List<Issue> issues,
        Progress progress,
        int hiddenOtherField // 분야 필터로 숨긴 이슈 수
) {

    /**
     * 요구사항 밑줄
     *
     * @param issueNos        이 요구사항이 걸린 패널 이슈 번호(no)
     * @param recentlyChanged 이전 버전과 문장이 다름
     * @param dimmed          분야 필터에서 벗어나 흐리게
     */
    public record Mark(Long requirementId, String label, int start, int end, List<Integer> issueNos,
                       boolean recentlyChanged, boolean dimmed) {
    }

    /**
     * 문장을 골라 올린 이슈의 원문 위치
     */
    public record QuoteMark(Long issueId, String label, int start, int end, String status) {
    }

    public record MissingNote(String section, Long issueId, String text) {
    }

    /**
     * @param no       이 패널 안 번호 (밑줄 번호와 같음)
     * @param location 섹션 제목
     * @param fields   걸린 요구사항들의 분야 (POLICY · UX · TECH 순, 요구사항이 없으면 빈 목록)
     */
    public record Issue(Long issueId, int no, String label, String title, String reason, String detectType,
                        String severity, String location, List<String> fields, boolean requestedToMe) {
    }

    public record Progress(int open, int resolved, int total) {
    }
}
