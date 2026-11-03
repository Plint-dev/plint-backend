package com.plint.domain.issue.dto;

import java.util.List;

/**
 * 의견 요청 대상 추천 (ISS-06)
 *
 * @param recommended 이슈와 같은 분야의 멤버 (없으면 이슈 타입에 맞는 직무의 멤버)
 * @param members     나머지 멤버
 */
public record OpinionCandidatesResponse(
        List<Candidate> recommended,
        List<Candidate> members
) {

    /**
     * @param alreadyRequested 이 이슈에서 의견을 요청받은 적 있는지
     * @param answered         이 이슈에 의견을 보낸 적 있는지 (화면에서 회색 · 못 고름)
     */
    public record Candidate(
            Long userId,
            String name,
            List<String> jobs,
            List<String> fields,
            boolean alreadyRequested,
            boolean answered
    ) {
    }
}
