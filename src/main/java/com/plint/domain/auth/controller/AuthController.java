package com.plint.domain.auth.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.auth.dto.EmailCodeSendRequest;
import com.plint.domain.auth.dto.EmailCodeSendResponse;
import com.plint.domain.auth.dto.EmailVerifyRequest;
import com.plint.domain.auth.dto.EmailVerifyResponse;
import com.plint.domain.auth.dto.GoogleAuthorizeResponse;
import com.plint.domain.auth.dto.GoogleAuthorizeResult;
import com.plint.domain.auth.dto.GoogleCallbackResult;
import com.plint.domain.auth.dto.LoginRequest;
import com.plint.domain.auth.dto.LoginResponse;
import com.plint.domain.auth.dto.LoginResult;
import com.plint.domain.auth.dto.PasswordResetCodeRequest;
import com.plint.domain.auth.dto.PasswordResetRequest;
import com.plint.domain.auth.dto.SignupRequest;
import com.plint.domain.auth.dto.SignupResponse;
import com.plint.domain.auth.dto.TokenRefreshResponse;
import com.plint.domain.auth.repository.OAuthStateRepository;
import com.plint.domain.auth.service.AuthService;
import com.plint.domain.auth.service.GoogleLoginService;
import com.plint.domain.auth.service.PasswordResetService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;
import com.plint.global.security.jwt.OAuthStateCookie;
import com.plint.global.security.jwt.RefreshTokenCookie;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final GoogleLoginService googleLoginService;
    private final PasswordResetService passwordResetService;
    private final RefreshTokenCookie refreshTokenCookie;
    private final OAuthStateCookie oAuthStateCookie;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.AUTH_404_USER_NOT_FOUND,
            ErrorCode.AUTH_409_EMAIL_ALREADY_VERIFIED,
            ErrorCode.AUTH_409_PASSWORD_ALREADY_SET,
            ErrorCode.AUTH_429_TOO_MANY_REQUESTS,
            ErrorCode.AUTH_503_MAIL_SEND_FAILED})
    @Operation(summary = "이메일 인증 코드 보내기 (AUTH-01)")
    @PostMapping("/email/code")
    public ApiResponse<EmailCodeSendResponse> sendEmailCode(@Valid @RequestBody EmailCodeSendRequest request) {
        return ApiResponse.success(authService.sendEmailCode(request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.AUTH_400_CODE_INVALID,
            ErrorCode.AUTH_400_PASSWORD_MISMATCH,
            ErrorCode.AUTH_400_PASSWORD_TOO_LONG,
            ErrorCode.AUTH_404_USER_NOT_FOUND,
            ErrorCode.AUTH_409_PASSWORD_ALREADY_SET,
            ErrorCode.AUTH_410_CODE_EXPIRED})
    @Operation(summary = "이메일 인증 코드 확인 (AUTH-02)",
            description = "purpose가 ADD_PASSWORD면 Google 계정에 password를 새 비밀번호로 추가. Refresh Token은 httpOnly 쿠키로 내려감")
    @PostMapping("/email/verify")
    public ResponseEntity<ApiResponse<EmailVerifyResponse>> verifyEmail(@Valid @RequestBody EmailVerifyRequest request) {
        return withRefreshCookie(authService.verifyEmail(request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.AUTH_400_PASSWORD_TOO_LONG,
            ErrorCode.AUTH_409_EMAIL_ALREADY_USED})
    @Operation(summary = "이메일 회원가입 (AUTH-03)")
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SignupResponse> signup(@Valid @RequestBody SignupRequest request) {
        return ApiResponse.success(authService.signup(request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.AUTH_401_LOGIN_FAILED,
            ErrorCode.AUTH_403_EMAIL_NOT_VERIFIED,
            ErrorCode.AUTH_429_LOGIN_LOCKED})
    @Operation(summary = "이메일 로그인 (AUTH-04)", description = "Refresh Token은 httpOnly 쿠키로 내려감. 10분 안에 5번 틀리면 잠금")
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(@Valid @RequestBody LoginRequest request) {
        return withRefreshCookie(authService.login(request));
    }

    @ApiErrors({ErrorCode.INVITE_404_NOT_FOUND,
            ErrorCode.INVITE_410_EXPIRED})
    @Operation(summary = "Google 로그인 주소 받기 (AUTH-05)",
            description = "받은 authorizeUrl로 브라우저를 이동. state 쿠키가 내려가니 credentials를 포함해 호출")
    @GetMapping("/oauth2/google/authorize")
    public ResponseEntity<ApiResponse<GoogleAuthorizeResponse>> googleAuthorize(
            @RequestParam(required = false) String inviteToken,
            @RequestParam(required = false) String redirect) {
        GoogleAuthorizeResult result = googleLoginService.authorize(inviteToken, redirect);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE,
                        oAuthStateCookie.create(result.state(), OAuthStateRepository.STATE_TTL).toString())
                .body(ApiResponse.success(result.response()));
    }

    // 실패해도 에러 JSON이 아니라 302로 /login?error=코드 이동
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "302",
            description = "성공: 프론트엔드로 이동 + Refresh Token 쿠키. 실패: `/login?error=코드`로 이동 "
                    + "(`AUTH_400_INVALID_STATE` 로그인 요청 만료 · `AUTH_401_OAUTH_FAILED` Google 로그인 실패 · "
                    + "`AUTH_403_EMAIL_NOT_VERIFIED` 등 로그인 에러 코드)",
            headers = @io.swagger.v3.oas.annotations.headers.Header(name = "Location", description = "이동할 주소"))
    @Operation(summary = "Google 로그인 콜백 (AUTH-06)",
            description = "Google이 부르는 주소. Refresh Token 쿠키를 설정하고 프론트엔드로 302 이동 (실패하면 /login?error=코드)")
    @GetMapping("/oauth2/google/callback")
    public ResponseEntity<Void> googleCallback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            @CookieValue(name = OAuthStateCookie.NAME, required = false) String cookieState) {
        GoogleCallbackResult result = googleLoginService.callback(code, state, cookieState, error);
        ResponseEntity.HeadersBuilder<?> response = ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, result.redirectUrl())
                .header(HttpHeaders.SET_COOKIE, oAuthStateCookie.delete().toString());
        if (result.refreshToken() != null) {
            response.header(HttpHeaders.SET_COOKIE, refreshTokenCookie.create(result.refreshToken()).toString());
        }
        return response.build();
    }

    @ApiErrors({ErrorCode.AUTH_401_REFRESH_EXPIRED})
    @Operation(summary = "토큰 재발급 (AUTH-07)", description = "refreshToken 쿠키로 새 Access Token 발급, Refresh Token도 새로 바꿈")
    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<TokenRefreshResponse>> refresh(
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken) {
        return withRefreshCookie(authService.refresh(refreshToken));
    }

    @Operation(summary = "로그아웃 (AUTH-08)", description = "이 기기(refreshToken 쿠키의 세션)만 로그아웃. 쿠키가 없으면 모든 기기")
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @AuthenticationPrincipal LoginUser loginUser,
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken) {
        authService.logout(loginUser.id(), refreshToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.delete().toString())
                .body(ApiResponse.success());
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.AUTH_429_TOO_MANY_REQUESTS,
            ErrorCode.AUTH_503_MAIL_SEND_FAILED})
    @Operation(summary = "비밀번호 재설정 코드 보내기 (AUTH-20)",
            description = "가입 여부와 관계없이 같은 응답. 비밀번호로 가입한 계정에만 6자리 코드를 보내고, "
                    + "Google로만 가입한 계정에는 Google 로그인 안내 메일을 보냄. 같은 이메일은 1분에 한 번")
    @PostMapping("/password/reset/code")
    public ApiResponse<EmailCodeSendResponse> sendPasswordResetCode(
            @Valid @RequestBody PasswordResetCodeRequest request) {
        return ApiResponse.success(passwordResetService.sendCode(request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.AUTH_400_CODE_INVALID,
            ErrorCode.AUTH_400_PASSWORD_TOO_LONG,
            ErrorCode.AUTH_410_CODE_EXPIRED})
    @Operation(summary = "비밀번호 재설정 (AUTH-21)",
            description = "코드가 맞으면 새 비밀번호로 바꾸고 모든 기기에서 로그아웃. 로그인은 새 비밀번호로 다시 (AUTH-04)")
    @PostMapping("/password/reset")
    public ApiResponse<Void> resetPassword(@Valid @RequestBody PasswordResetRequest request) {
        passwordResetService.reset(request);
        return ApiResponse.success();
    }

    private <T> ResponseEntity<ApiResponse<T>> withRefreshCookie(LoginResult<T> result) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.create(result.refreshToken()).toString())
                .body(ApiResponse.success(result.response()));
    }
}
