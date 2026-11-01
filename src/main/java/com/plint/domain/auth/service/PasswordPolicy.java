package com.plint.domain.auth.service;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 비밀번호 규칙. 가입(AUTH-03)은 요청 검증으로, 비밀번호 추가(AUTH-02 ADD_PASSWORD)는 여기서 같은 규칙으로 확인
 */
public final class PasswordPolicy {

    public static final String REGEX = "^(?=.*[A-Za-z])(?=.*\\d)\\S+$";
    public static final String MESSAGE = "영문과 숫자를 함께 쓰고 공백은 넣을 수 없습니다.";
    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 72;

    // BCrypt는 72바이트까지만 반영
    private static final int BCRYPT_MAX_BYTES = 72;
    private static final Pattern PATTERN = Pattern.compile(REGEX);

    private PasswordPolicy() {
    }

    public static void validate(String password) {
        if (password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "비밀번호는 8~72자로 써 주세요.");
        }
        if (!PATTERN.matcher(password).matches()) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, MESSAGE);
        }
        validateBytes(password);
    }

    // @Size는 글자 수 기준이라 한글 등은 BCrypt 한도(72바이트)를 넘을 수 있음
    public static void validateBytes(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new BusinessException(ErrorCode.AUTH_400_PASSWORD_TOO_LONG);
        }
    }
}
