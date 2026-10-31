package com.plint.domain.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record EmailVerifyRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Pattern(regexp = "^\\d{6}$", message = "6자리 숫자여야 합니다.") String code,
        String password // ADD_PASSWORD일 때 새 비밀번호 (#12에서 처리)
) {
}
