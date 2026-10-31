package com.plint.domain.auth.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.auth.dto.EmailCodeSendRequest;
import com.plint.domain.auth.dto.EmailCodeSendResponse;
import com.plint.domain.auth.dto.EmailVerifyRequest;
import com.plint.domain.auth.dto.EmailVerifyResponse;
import com.plint.domain.auth.dto.LoginResult;
import com.plint.domain.auth.dto.SignupRequest;
import com.plint.domain.auth.dto.SignupResponse;
import com.plint.domain.auth.service.AuthService;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.jwt.RefreshTokenCookie;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookie refreshTokenCookie;

    @Operation(summary = "이메일 인증 코드 보내기 (AUTH-01)")
    @PostMapping("/email/code")
    public ApiResponse<EmailCodeSendResponse> sendEmailCode(@Valid @RequestBody EmailCodeSendRequest request) {
        return ApiResponse.success(authService.sendEmailCode(request));
    }

    @Operation(summary = "이메일 인증 코드 확인 (AUTH-02)", description = "Refresh Token은 httpOnly 쿠키로 내려감")
    @PostMapping("/email/verify")
    public ResponseEntity<ApiResponse<EmailVerifyResponse>> verifyEmail(@Valid @RequestBody EmailVerifyRequest request) {
        LoginResult result = authService.verifyEmail(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.create(result.refreshToken()).toString())
                .body(ApiResponse.success(result.response()));
    }

    @Operation(summary = "이메일 회원가입 (AUTH-03)")
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SignupResponse> signup(@Valid @RequestBody SignupRequest request) {
        return ApiResponse.success(authService.signup(request));
    }
}
