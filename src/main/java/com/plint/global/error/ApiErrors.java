package com.plint.global.error;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Swagger에 보여 줄 API별 에러 응답. 상태 코드별로 묶여 code · message 예시로 표시됨.
 * 401(로그인 필요 · 토큰 만료)과 500은 SwaggerConfig가 자동으로 붙이므로 여기 적지 않음
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ApiErrors {

    ErrorCode[] value();
}
