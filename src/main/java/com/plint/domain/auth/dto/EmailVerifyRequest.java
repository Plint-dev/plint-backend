package com.plint.domain.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record EmailVerifyRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Pattern(regexp = "^\\d{6}$", message = "6자리 숫자여야 합니다.") String code,
        // 가입할 때 입력한 비밀번호. 남이 먼저 가입해 둔 계정을 인증하지 못하게 확인
        @NotBlank String password
) {
}
