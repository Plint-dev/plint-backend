package com.plint.domain.auth.dto;

public record GoogleAuthorizeResponse(
        String authorizeUrl // 브라우저를 이 주소로 이동시키면 Google 로그인 화면이 열림
) {
}
