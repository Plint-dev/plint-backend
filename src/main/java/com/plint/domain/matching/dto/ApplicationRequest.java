package com.plint.domain.matching.dto;

import java.util.List;

/**
 * 지원하기 (MAT-11). 같은 역할에 임시 저장한 지원서가 있으면 그 지원서를 고침
 *
 * @param answers 팀 질문 답변 (index는 1부터)
 * @param consent 개인정보 수집 · 이용 동의 (제출할 때 필수)
 * @param submit  false = 임시 저장, true = 지원하기
 */
public record ApplicationRequest(
        Long postRoleId,
        List<Answer> answers,
        Boolean consent,
        Boolean submit,
        Long profileId // 보낼 지원용 프로필 (없으면 기본 프로필)
) {

    public record Answer(Integer index, String answer) {
    }
}
