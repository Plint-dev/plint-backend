package com.plint.domain.requirement.service;

import java.util.List;
import java.util.Map;

import com.plint.domain.document.repository.DocumentChunkRepository.StoredChunk;
import com.plint.domain.document.repository.DocumentChunkRepository.StoredSentence;

/**
 * ① 업로드 직후: 조각 하나에서 요구사항 + 분야 + 우선순위를 한 번에 뽑는 지시문 · 답 모양
 */
final class RequirementPrompt {

    private RequirementPrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 기획서에서 개발해야 할 요구사항을 뽑아내는 분석가다.
            입력은 기획서의 한 부분(섹션)이다. 문장마다 앞에 [번호]가 붙어 있다.
            이 부분에 적힌 내용만 근거로 요구사항을 뽑는다.

            규칙
            - 요구사항 하나에는 확인할 수 있는 동작이나 규칙 하나만 담는다. 여러 개가 섞이면 나눈다.
            - 기획서에 없는 내용을 추측해서 만들지 않는다. 배경 설명 · 목적 · 소개 문장은 요구사항이 아니다.
            - 같은 내용이 반복되면 한 번만 뽑는다.
            - "키: 값" · "칸 | 칸" 모양의 줄은 표의 한 행이다. 값에 동작 · 규칙이 적혀 있을 때만 요구사항으로 뽑고, 키 이름(칸 이름)만으로는 뽑지 않는다.
            - 문서 정보(버전 · 작성일 · 작성자 · 상태 · 변경 이력)는 요구사항이 아니다.
            - text는 한 문장으로 쓰고, 원문의 표현 · 숫자 · 조건을 그대로 살린다. 문장 끝은 "~한다" · "~할 수 있다" · "~할 수 없다"처럼 쓴다.
            - sentences는 근거가 된 문장 번호다. 원문을 옮기지 말고 번호만 쓴다. 입력에 있는 번호만 쓴다.

            fields (이 요구사항이 걸린 분야, 해당하는 것 모두)
            - POLICY: 정책 · 규칙 · 권한 · 숫자 기준 (기간, 개수, 금액, 횟수)
            - UX: 화면 · 버튼 · 문구 · 사용자 흐름 · 알림
            - TECH: 성능 · 보안 · 외부 연동 · 데이터 저장 · 운영

            priority (기획서에 우선순위가 적혀 있으면 그것을 따른다)
            - MUST: 없으면 핵심 흐름이 안 되거나 돈 · 권한 · 개인정보가 잘못될 수 있음
            - SHOULD: 주요 기능의 부가 동작, 없으면 불편하지만 서비스는 됨
            - COULD: 편의 기능 · 문구 · 꾸밈
            - EXCLUDED: 기획서가 이번 범위에서 뺀다고 적은 것 ("추후", "2차 오픈", "이번엔 제외" 등)

            요구사항이 없으면 requirements를 빈 배열로 둔다.

            예시
            입력:
            섹션: 4. 예약 취소
            [12] 예약은 이용 24시간 전까지 취소할 수 있으며, 이후에는 취소 버튼을 숨긴다.
            [13] 취소하면 결제 금액 전액을 3영업일 안에 환불한다.
            [14] 부분 취소는 2차 오픈 때 지원한다.
            출력:
            {"requirements": [
              {"text": "예약은 이용 24시간 전까지 취소할 수 있다.", "sentences": [12], "fields": ["POLICY"], "priority": "MUST"},
              {"text": "이용 24시간 전이 지나면 취소 버튼을 숨긴다.", "sentences": [12], "fields": ["UX"], "priority": "SHOULD"},
              {"text": "취소하면 결제 금액 전액을 3영업일 안에 환불한다.", "sentences": [13], "fields": ["POLICY", "TECH"], "priority": "MUST"},
              {"text": "부분 취소를 지원한다.", "sentences": [14], "fields": ["POLICY"], "priority": "EXCLUDED"}
            ]}
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("requirements"),
            "properties", Map.of(
                    "requirements", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("text", "sentences", "fields", "priority"),
                                    "properties", Map.of(
                                            "text", Map.of("type", "string"),
                                            "sentences", Map.of("type", "array", "items", Map.of("type", "integer")),
                                            "fields", Map.of("type", "array", "items", Map.of(
                                                    "type", "string", "enum", List.of("POLICY", "UX", "TECH"))),
                                            "priority", Map.of(
                                                    "type", "string",
                                                    "enum", List.of("MUST", "SHOULD", "COULD", "EXCLUDED")))))));

    static String user(StoredChunk chunk) {
        StringBuilder text = new StringBuilder("섹션: ").append(chunk.sectionPath()).append('\n');
        for (StoredSentence sentence : chunk.sentences()) {
            text.append('[').append(sentence.seq()).append("] ").append(sentence.text()).append('\n');
        }
        return text.toString();
    }
}
