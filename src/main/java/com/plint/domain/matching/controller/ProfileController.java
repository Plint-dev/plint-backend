package com.plint.domain.matching.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.matching.dto.GithubAuthorizeResponse;
import com.plint.domain.matching.dto.ProfileRequest;
import com.plint.domain.matching.dto.ProfileResponse;
import com.plint.domain.matching.service.ProfileService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/me/profile")
public class ProfileController {

    private final ProfileService profileService;

    @ApiErrors({ErrorCode.AUTH_404_USER_NOT_FOUND})
    @Operation(summary = "팀 찾기 프로필 조회 (MAT-07)", description = "기본 지원용 프로필. 아직 만들지 않았으면 exists false")
    @GetMapping
    public ApiResponse<ProfileResponse> get(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.success(profileService.get(loginUser.id()));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION})
    @Operation(summary = "팀 찾기 프로필 저장 (MAT-08)",
            description = "기본 지원용 프로필을 통째로 바꿈(없으면 만듦). 역할 1개 이상. GitHub을 연결했으면 githubUrl은 연결한 계정 주소로 보임")
    @PutMapping
    public ApiResponse<Void> save(@AuthenticationPrincipal LoginUser loginUser, @RequestBody ProfileRequest request) {
        profileService.save(loginUser.id(), request);
        return ApiResponse.success();
    }

    @ApiErrors({ErrorCode.MATCH_400_PROFILE_REQUIRED,
            ErrorCode.COMMON_500_INTERNAL_ERROR})
    @Operation(summary = "프로필 GitHub 연결 시작 (MAT-09)",
            description = "받은 authorizeUrl로 이동. redirect = 연결 후 돌아갈 프론트 경로 (기본 /find-team/profile)")
    @GetMapping("/github/authorize")
    public ApiResponse<GithubAuthorizeResponse> authorizeGithub(@AuthenticationPrincipal LoginUser loginUser,
                                                                @RequestParam(required = false) String redirect) {
        return ApiResponse.success(profileService.authorizeGithub(loginUser.id(), redirect));
    }

    // 실패해도 에러 JSON이 아니라 302로 프론트 경로?error=코드 이동
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "302",
            description = "성공: 프론트 경로?github=connected. 실패: ?error=코드 (`MATCH_401_GITHUB_FAILED` 인증 실패 · 취소, "
                    + "`AUTH_400_INVALID_STATE` 요청 만료)",
            headers = @io.swagger.v3.oas.annotations.headers.Header(name = "Location", description = "이동할 주소"))
    @Operation(summary = "프로필 GitHub 연결 콜백 (MAT-10)", description = "GitHub이 부르는 주소 (토큰 없이). GitHub 토큰은 저장하지 않음")
    @GetMapping("/github/callback")
    public ResponseEntity<Void> githubCallback(@RequestParam(required = false) String code,
                                               @RequestParam(required = false) String state,
                                               @RequestParam(required = false) String error) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, profileService.githubCallback(code, state, error))
                .build();
    }
}
