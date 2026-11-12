package com.plint.domain.version.dto;

/**
 * @param applied   AI 추천으로 정한 항목 수
 * @param remaining 남은 확인 항목 수 (AI 추천이 없는 항목만 남음, 보통 0)
 */
public record MatchAcceptAiResponse(int applied, int remaining) {
}
