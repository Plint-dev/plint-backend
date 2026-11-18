package com.plint.domain.notice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * @param kind MAINTENANCE(점검) / UPDATE(업데이트) / NOTICE(안내)
 */
public record NoticeCreateRequest(
        @NotNull @Pattern(regexp = "MAINTENANCE|UPDATE|NOTICE", message = "kind는 MAINTENANCE / UPDATE / NOTICE 중에서 보내 주세요.")
        String kind,
        @NotBlank @Size(max = 100) String title,
        @NotBlank @Size(max = 5000) String content
) {
}
