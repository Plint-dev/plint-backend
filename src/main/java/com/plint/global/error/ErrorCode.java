package com.plint.global.error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 에러 코드 이름 = 응답 code. 형식은 도메인_상태_이유 (예: ISSUE_403_CANNOT_DECIDE)
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // 공통
    COMMON_400_VALIDATION(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),
    COMMON_400_INVALID_JSON(HttpStatus.BAD_REQUEST, "요청 본문 형식이 올바르지 않습니다."),
    COMMON_400_MISSING_PARAMETER(HttpStatus.BAD_REQUEST, "필수 요청 값이 없습니다."),
    COMMON_400_TYPE_MISMATCH(HttpStatus.BAD_REQUEST, "요청 값의 타입이 올바르지 않습니다."),
    COMMON_401_UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    COMMON_403_FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다."),
    COMMON_404_NOT_FOUND(HttpStatus.NOT_FOUND, "대상을 찾을 수 없습니다."),
    COMMON_405_METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),
    COMMON_500_INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.");

    // 도메인별 에러는 아래에 주석으로 구분해서 추가 (예: ISSUE_404_NOT_FOUND, ISSUE_409_ALREADY_DECIDED)

    private final HttpStatus status;
    private final String message;

    public String getCode() {
        return name();
    }
}
