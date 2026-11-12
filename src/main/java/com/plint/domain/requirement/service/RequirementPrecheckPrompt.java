package com.plint.domain.requirement.service;

import java.util.List;
import java.util.Map;

import com.plint.domain.requirement.repository.RequirementAddRepository.Nearby;

/**
 * 원문에서 요구사항을 추가하기 전 사전 충돌 검사: 새 문장 하나와 가까운 기존 요구사항 몇 개를 한 번에 비교
 */
final class RequirementPrecheckPrompt {

    private RequirementPrecheckPrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 기획서에 새 요구사항 문장을 추가하기 전에, 기존 요구사항과 충돌하는지 판정하는 검토자다.
            입력은 새 문장 하나와 그와 비슷한 기존 요구사항 몇 개(R-번호 · 섹션 · 문장)다.

            충돌: 같은 대상 · 같은 상황에 대해 개발자가 둘 다 따를 수 없다
            - 서로 반대다 (예: 취소 가능 vs 취소 불가)
            - 같은 대상의 숫자 기준(기간 · 개수 · 금액 · 횟수)이 다르다
            - 한쪽은 꼭 해야 한다고, 다른 쪽은 하지 않는다고 한다
            충돌이 아님
            - 대상(역할 · 화면 · 상황)이 다르다
            - 같은 내용을 다르게 적은 중복이거나, 한쪽이 다른 쪽을 더 자세히 설명할 뿐이다
            - 주제만 비슷하다. 확신이 없으면 충돌이 아니다

            conflict: 충돌이면 true
            requirement: 가장 크게 부딪히는 기존 요구사항의 R-번호 (충돌이 아니면 빈 문자열)
            reason: 충돌이면 왜 부딪히는지 30자 안팎 한 줄 (예: "가입 시간 목표와 부딪혀요"), 아니면 빈 문자열
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("conflict", "requirement", "reason"),
            "properties", Map.of(
                    "conflict", Map.of("type", "boolean"),
                    "requirement", Map.of("type", "string"),
                    "reason", Map.of("type", "string")));

    static String user(String text, List<Nearby> nearby) {
        StringBuilder user = new StringBuilder("새 문장: ").append(text).append("\n\n기존 요구사항\n");
        for (Nearby requirement : nearby) {
            user.append("- ").append(requirement.label()).append(" [")
                    .append(requirement.section() == null ? "" : requirement.section()).append("] ")
                    .append(requirement.text()).append('\n');
        }
        return user.toString();
    }
}
