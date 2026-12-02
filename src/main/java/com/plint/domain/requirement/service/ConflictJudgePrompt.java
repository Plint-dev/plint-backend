package com.plint.domain.requirement.service;

import java.util.List;
import java.util.Map;

import com.plint.domain.document.repository.DocumentChunkRepository.StoredSentence;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Pair;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Side;

/**
 * ① 업로드 직후: 요구사항 쌍 여러 개를 한 번에 보내 충돌 여부 · 유형 · 심각도 · 근거를 받는 지시문 · 답 모양.
 * 측정에서 오탐이 많았던 경우(같은 문장에 예외가 이미 있음, 대상이 다름, 중복)를 충돌로 보지 않게 적어 둠.
 * 반복 실험(2026-12-02)에서 되풀이된 오탐(이어지는 규칙, 일반 규칙과 예외, 함께 성립, 한 문장을 나눈 요구사항)도 추가.
 * 예시는 실험용 기획서와 다른 주제로 씀. 온도는 claude-haiku-5-5가 기본값 외 값을 받지 않아 지정하지 않음
 */
final class ConflictJudgePrompt {

    private ConflictJudgePrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 기획서의 요구사항 두 개를 비교해, 개발자가 둘 다 따를 수 없는 충돌이 있는지 판정하는 검토자다.
            입력은 요구사항 쌍 여러 개다. 쌍마다 A · B 요구사항 문장, 섹션, 우선순위(MUST / SHOULD / COULD / EXCLUDED),
            그리고 근거가 된 기획서 원문 문장이 [번호]와 함께 있다. 판정은 원문 문장을 기준으로 한다.

            type
            - CONTRADICTION: 같은 대상 · 같은 상황에 대해 둘을 동시에 만족할 수 없다 (예: 취소 가능 vs 취소 불가)
            - NUMERIC: 같은 대상의 숫자 기준(기간 · 개수 · 금액 · 용량 · 횟수)이 서로 다르다
            - PRIORITY: 같은 기능을 한쪽은 꼭 해야 한다고(MUST), 다른 쪽은 이번 범위에서 뺀다고(EXCLUDED) 하는 등 범위 · 우선순위가 어긋난다
            - AMBIGUOUS: 함께 읽으면 적용 범위나 조건이 불분명해 개발자마다 다르게 구현할 수 있다
            - NONE: 충돌이 아니다

            NONE으로 판정할 것 (충돌로 착각하기 쉬운 경우)
            - 대상이 다르다: 역할(관리자 · 일반 회원 등), 상황, 화면, 버전, 요금제가 다르면 함께 만족할 수 있다
            - 원문에 예외나 조건이 이미 적혀 있어 함께 읽으면 맞는다 (예: "관리자는 결정한다. 단, 요구사항 이슈는 기획자만")
            - 같은 내용을 다르게 적은 중복이다. 중복은 충돌이 아니다
            - 한쪽이 다른 쪽을 더 자세히 설명할 뿐이다
            - 주제만 비슷하다. 확신이 없으면 NONE이다
            - 앞뒤로 이어지는 규칙이다: 기간 · 시간 · 횟수를 단계로 나눠 단계마다 다른 처리를 정했고, 구간이 겹치지 않는다
              (예: "주차 30분까지 무료" ↔ "30분이 넘으면 10분마다 500원", "1시간 늦으면 경고" ↔ "3시간 늦으면 이용 정지").
              같은 구간 · 같은 경우에 결론이 다를 때만 충돌이다 (예: "출차 10분 전까지 무료" ↔ "출차 30분 전까지 무료")
            - 일반 규칙과 그 예외다: 한쪽이 다른 쪽 대상의 일부(특정 종류 · 특정 사람 · 특정 경우)만 따로 정했다
              (예: "직원은 재택근무를 신청할 수 있다" ↔ "입사 첫 달에는 재택근무를 신청할 수 없다").
              같은 대상 전체를 두고 "모두"와 "~만"처럼 정면으로 다르면 예외가 아니라 충돌이다
            - 함께 성립한다: 두 규칙을 동시에 지키는 구현이 있다
              (예: "쿠폰을 여러 장 받아 둘 수 있다" ↔ "결제 한 번에 쿠폰은 한 장만 쓴다")
            - 원문 한 문장을 둘로 나눈 요구사항끼리다: A와 B의 원문 문장이 같거나, 한 문장의 조건과 그때 할 일을 나눠 가졌다
              (예: "결제하지 않으면 차단기를 열지 않는다" ↔ "결제 방법을 화면에 안내한다"). 이어서 하는 동작이지 충돌이 아니다

            severity (NONE이면 NONE)
            - HIGH: 돈 · 권한 · 개인정보 · 핵심 흐름이 잘못 구현될 수 있다
            - MEDIUM: 기능 동작이 달라지지만 되돌리기 쉽다
            - LOW: 문구 · 표시 정도의 차이다

            title: 충돌이면 이슈 제목. 양쪽 핵심을 몇 단어로 줄여 "A 요약 ↔ B 요약"으로 40자 안에 쓴다
              (예: "가입 30초 이내 ↔ 2단계 인증 필수", "픽업 2시간 전 취소 ↔ 24시간 전까지만"). NONE이면 빈 문자열.
            reason: 충돌이면 어느 부분이 왜 부딪히는지 원문 표현을 짚어 한두 문장으로 쓴다. 화면에 그대로 보이므로
              [번호]는 쓰지 않는다 (번호는 sentences에만). NONE이면 빈 문자열.
            sentences: 충돌의 근거가 된 원문 문장 번호 (A · B 양쪽에서). 입력에 있는 번호만 쓴다. NONE이면 빈 배열.
            pair: 입력의 쌍 번호. 모든 쌍에 대해 하나씩 답한다.
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("judgments"),
            "properties", Map.of(
                    "judgments", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("pair", "type", "severity", "title", "reason", "sentences"),
                                    "properties", Map.of(
                                            "pair", Map.of("type", "integer"),
                                            "type", Map.of("type", "string", "enum",
                                                    List.of("CONTRADICTION", "NUMERIC", "PRIORITY", "AMBIGUOUS", "NONE")),
                                            "severity", Map.of("type", "string", "enum",
                                                    List.of("HIGH", "MEDIUM", "LOW", "NONE")),
                                            "title", Map.of("type", "string"),
                                            "reason", Map.of("type", "string"),
                                            "sentences", Map.of("type", "array", "items", Map.of("type", "integer")))))));

    /**
     * @param pairs 쌍 번호는 1부터 이 순서대로
     */
    static String user(List<Pair> pairs) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < pairs.size(); i++) {
            text.append("[쌍 ").append(i + 1).append("]\n");
            side(text, "A", pairs.get(i).a());
            side(text, "B", pairs.get(i).b());
            text.append('\n');
        }
        return text.toString();
    }

    private static void side(StringBuilder text, String label, Side side) {
        text.append(label).append(" (섹션: ").append(side.sectionTitle() == null ? "-" : side.sectionTitle())
                .append(", 우선순위: ").append(side.priority() == null ? "-" : side.priority()).append("): ")
                .append(side.text()).append('\n');
        for (StoredSentence sentence : side.sentences()) {
            text.append("  [").append(sentence.seq()).append("] ").append(sentence.text()).append('\n');
        }
    }
}
