package com.plint.domain.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SignupRequest(
        @NotBlank @Size(max = 50) String name,
        @NotBlank @Email @Size(max = 255) String email,
        // BCrypt는 72바이트까지만 반영해서 최대 길이를 둠
        @NotBlank
        @Size(min = 8, max = 72)
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d)\\S+$", message = "영문과 숫자를 함께 쓰고 공백은 넣을 수 없습니다.")
        String password,
        String inviteToken // 초대 링크 가입은 #13에서 처리
) {
}
