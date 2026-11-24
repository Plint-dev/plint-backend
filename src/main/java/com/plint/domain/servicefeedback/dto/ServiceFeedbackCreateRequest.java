package com.plint.domain.servicefeedback.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Plint 피드백 보내기 본문
 *
 * @param kind INCONVENIENT(불편) / BUG(오류) / SUGGESTION(제안) / ETC(기타)
 */
public record ServiceFeedbackCreateRequest(
        @NotNull @Pattern(regexp = "INCONVENIENT|BUG|SUGGESTION|ETC",
                message = "kind는 INCONVENIENT / BUG / SUGGESTION / ETC 중에서 보내 주세요.")
        String kind,
        @NotBlank @Size(max = 2000) String content
) {
}
