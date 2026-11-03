package com.plint.domain.requirement.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * @param priority MUST(필수) / SHOULD(권장) / COULD(선택) / EXCLUDED(이번엔 제외)
 */
public record PriorityUpdateRequest(
        @NotBlank String priority
) {
}
