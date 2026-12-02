package com.plint.domain.auth.controller;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.auth.dto.PasswordChangeRequest;
import com.plint.domain.auth.dto.SessionResponse;
import com.plint.domain.auth.service.AccountSecurityService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;
import com.plint.global.security.jwt.RefreshTokenCookie;

/**
 * 계정 보안 (AUTH-17 ~ 19 · 22). 기기 API는 refreshToken 쿠키가 실리는 /api/v1/auth 아래에 둠 (지금 기기를 알기 위해)
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class AccountSecurityController {

    private final AccountSecurityService accountSecurityService;
    private final RefreshTokenCookie refreshTokenCookie;

    @Operation(summary = "로그인한 기기 목록 (AUTH-17)", description = "최근에 쓴 순. current = 지금 이 화면을 연 기기")
    @GetMapping("/auth/sessions")
    public ApiResponse<List<SessionResponse>> sessions(
            @AuthenticationPrincipal LoginUser loginUser,
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken) {
        return ApiResponse.success(accountSecurityService.sessions(loginUser.id(), refreshToken));
    }

    @ApiErrors({ErrorCode.AUTH_404_SESSION_NOT_FOUND})
    @Operation(summary = "기기 하나 로그아웃 (AUTH-18)",
            description = "그 기기의 Refresh Token을 지움. 이미 받은 Access Token은 만료(30분)까지 남음. 지금 기기면 쿠키도 지움")
    @DeleteMapping("/auth/sessions/{sessionId}")
    public ResponseEntity<ApiResponse<Void>> logoutSession(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable String sessionId,
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken) {
        boolean current = accountSecurityService.logoutSession(loginUser.id(), sessionId, refreshToken);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (current) {
            response.header(HttpHeaders.SET_COOKIE, refreshTokenCookie.delete().toString());
        }
        return response.body(ApiResponse.success());
    }

    @ApiErrors({ErrorCode.AUTH_401_REFRESH_EXPIRED})
    @Operation(summary = "다른 기기 · 모든 기기 로그아웃 (AUTH-18)",
            description = "others=true(기본)면 지금 기기만 남기고 로그아웃(지금 기기의 refreshToken 쿠키 필요), "
                    + "false면 지금 기기까지 모두 로그아웃하고 쿠키를 지움")
    @DeleteMapping("/auth/sessions")
    public ResponseEntity<ApiResponse<Map<String, Integer>>> logoutAll(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam(defaultValue = "true") boolean others,
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken) {
        int count = accountSecurityService.logoutAll(loginUser.id(), refreshToken, others);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (!others) {
            response.header(HttpHeaders.SET_COOKIE, refreshTokenCookie.delete().toString());
        }
        return response.body(ApiResponse.success(Map.of("loggedOut", count)));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.AUTH_400_CURRENT_PASSWORD_WRONG,
            ErrorCode.AUTH_400_PASSWORD_TOO_LONG,
            ErrorCode.AUTH_429_LOGIN_LOCKED})
    @Operation(summary = "비밀번호 변경 (AUTH-22)",
            description = "현재 비밀번호를 확인하고 새 비밀번호로 바꿈. 지금 기기만 남기고 다른 기기는 로그아웃. "
                    + "Google로만 가입한 계정은 400. 현재 비밀번호를 10분 안에 5번 틀리면 로그인과 함께 잠김")
    @PatchMapping("/auth/password")
    public ApiResponse<Map<String, Integer>> changePassword(
            @AuthenticationPrincipal LoginUser loginUser,
            @Valid @RequestBody PasswordChangeRequest request,
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken) {
        int count = accountSecurityService.changePassword(loginUser.id(), request, refreshToken);
        return ApiResponse.success(Map.of("loggedOut", count));
    }

    @ApiErrors({ErrorCode.USER_409_OWNER_TRANSFER_REQUIRED})
    @Operation(summary = "계정 삭제 (AUTH-19)",
            description = "되돌릴 수 없음. 대표 관리자인 팀이 있으면 409(위임 후 가능). 모든 팀에서 나가고 모든 기기 로그아웃. "
                    + "남긴 이슈 · 의견은 '탈퇴한 사용자'로 남고, 같은 이메일로 다시 가입할 수 있음")
    @DeleteMapping("/me")
    public ResponseEntity<ApiResponse<Void>> deleteAccount(@AuthenticationPrincipal LoginUser loginUser) {
        accountSecurityService.deleteAccount(loginUser.id());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.delete().toString())
                .body(ApiResponse.success());
    }
}
