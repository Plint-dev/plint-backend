package com.plint.domain.matching.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.matching.dto.ApplicantProfileRequest;
import com.plint.domain.matching.dto.ApplicantProfileResponse;
import com.plint.domain.matching.service.ProfileService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

/**
 * 팀 찾기 지원용 프로필 여러 개 (MAT-21 ~ 25). 공고에 지원할 때 하나를 골라 보냄 (안 고르면 기본 프로필)
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/me/profiles")
public class ApplicantProfileController {

    private final ProfileService profileService;

    @Operation(summary = "지원용 프로필 목록 (MAT-21)", description = "기본 프로필 먼저, 그다음 최근에 고친 순")
    @GetMapping
    public ApiResponse<List<ApplicantProfileResponse>> list(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.success(profileService.list(loginUser.id()));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.MATCH_409_PROFILE_LIMIT})
    @Operation(summary = "지원용 프로필 추가 (MAT-22)",
            description = "5개까지. 첫 프로필이면 기본 프로필. 칸 규칙은 MAT-08과 같고 title(50자) 필수")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ApplicantProfileResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                        @RequestBody ApplicantProfileRequest request) {
        return ApiResponse.success(profileService.create(loginUser.id(), request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.MATCH_404_PROFILE_NOT_FOUND})
    @Operation(summary = "지원용 프로필 수정 (MAT-23)", description = "통째로 바꿈. 이미 보낸 지원서는 지원 당시 내용 그대로")
    @PutMapping("/{profileId}")
    public ApiResponse<ApplicantProfileResponse> update(@AuthenticationPrincipal LoginUser loginUser,
                                                        @PathVariable Long profileId,
                                                        @RequestBody ApplicantProfileRequest request) {
        return ApiResponse.success(profileService.update(loginUser.id(), profileId, request));
    }

    @ApiErrors({ErrorCode.MATCH_404_PROFILE_NOT_FOUND})
    @Operation(summary = "지원용 프로필 삭제 (MAT-24)",
            description = "기본 프로필을 지우면 가장 최근에 고친 프로필이 기본이 됨. 마지막 하나도 지울 수 있음(지원 전 다시 만들어야 함)")
    @DeleteMapping("/{profileId}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long profileId) {
        profileService.delete(loginUser.id(), profileId);
        return ApiResponse.success();
    }

    @ApiErrors({ErrorCode.MATCH_404_PROFILE_NOT_FOUND})
    @Operation(summary = "기본 지원용 프로필 지정 (MAT-25)", description = "기본은 하나. 지원할 때 프로필을 안 고르면 기본 프로필을 보냄")
    @PutMapping("/{profileId}/default")
    public ApiResponse<ApplicantProfileResponse> makeDefault(@AuthenticationPrincipal LoginUser loginUser,
                                                             @PathVariable Long profileId) {
        return ApiResponse.success(profileService.makeDefault(loginUser.id(), profileId));
    }
}
