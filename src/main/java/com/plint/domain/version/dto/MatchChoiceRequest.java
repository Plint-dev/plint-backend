package com.plint.domain.version.dto;

/**
 * @param finalChoice SAME_EDITED(같은 문장을 고친 것) / NEW(새로 생긴 문장)
 */
public record MatchChoiceRequest(String finalChoice) {
}
