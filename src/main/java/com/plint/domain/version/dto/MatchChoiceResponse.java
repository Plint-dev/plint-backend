package com.plint.domain.version.dto;

/**
 * @param remaining   남은 확인 항목 수
 * @param nextMatchId 다음 확인 항목 (없으면 null)
 */
public record MatchChoiceResponse(Long matchId, String finalChoice, int remaining, Long nextMatchId) {
}
