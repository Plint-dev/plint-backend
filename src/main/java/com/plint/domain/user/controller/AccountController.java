package com.plint.domain.user.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.plint.domain.user.dto.AccountResponse;
import com.plint.domain.user.dto.HomeSettingsRequest;
import com.plint.domain.user.dto.HomeSettingsResponse;
import com.plint.domain.user.dto.NameUpdateRequest;
import com.plint.domain.user.service.AccountService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/me")
public class AccountController {

    private final AccountService accountService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION})
    @Operation(summary = "이름 변경 (AUTH-13)", description = "팀원에게 보이는 이름. 1 ~ 50자, 앞뒤 공백은 지움")
    @PatchMapping
    public ApiResponse<AccountResponse> rename(@AuthenticationPrincipal LoginUser loginUser,
                                               @Valid @RequestBody NameUpdateRequest request) {
        return ApiResponse.success(accountService.rename(loginUser.id(), request.name()));
    }

    @ApiErrors({ErrorCode.USER_400_INVALID_IMAGE})
    @Operation(summary = "프로필 이미지 올리기 (AUTH-14)",
            description = "PNG · JPG · WEBP 5MB 이하 (파일 내용으로 확인). 응답의 profileImageUrl은 1시간 동안 열리는 링크")
    @PutMapping(value = "/profile-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<AccountResponse> uploadProfileImage(@AuthenticationPrincipal LoginUser loginUser,
                                                           @RequestPart MultipartFile file) {
        return ApiResponse.success(accountService.uploadProfileImage(loginUser.id(), file));
    }

    @Operation(summary = "프로필 이미지 삭제 (AUTH-14)", description = "지우면 글자 아바타")
    @DeleteMapping("/profile-image")
    public ApiResponse<AccountResponse> removeProfileImage(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.success(accountService.removeProfileImage(loginUser.id()));
    }

    @Operation(summary = "홈 칸 설정 조회 (AUTH-15)",
            description = "관리자 공지 칸을 뺀 3칸의 순서. 저장한 적 없으면 WEEK_ISSUES · PROJECT_ISSUES · MY_REQUESTS")
    @GetMapping("/home-settings")
    public ApiResponse<HomeSettingsResponse> homeSettings(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.success(accountService.homeSettings(loginUser.id()));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION})
    @Operation(summary = "홈 칸 설정 저장 (AUTH-16)", description = "available 중 서로 다른 3개를 칸 순서대로")
    @PutMapping("/home-settings")
    public ApiResponse<HomeSettingsResponse> saveHomeSettings(@AuthenticationPrincipal LoginUser loginUser,
                                                              @Valid @RequestBody HomeSettingsRequest request) {
        return ApiResponse.success(accountService.saveHomeSettings(loginUser.id(), request.widgets()));
    }
}
