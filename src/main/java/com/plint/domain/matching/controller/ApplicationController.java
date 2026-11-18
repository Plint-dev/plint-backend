package com.plint.domain.matching.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.matching.dto.ApplicantListResponse;
import com.plint.domain.matching.dto.ApplicationDetailResponse;
import com.plint.domain.matching.dto.ApplicationRequest;
import com.plint.domain.matching.dto.ApplicationStatusResponse;
import com.plint.domain.matching.dto.MyApplicationResponse;
import com.plint.domain.matching.dto.NoteRequest;
import com.plint.domain.matching.dto.NoteResponse;
import com.plint.domain.matching.dto.StageRequest;
import com.plint.domain.matching.dto.StageResponse;
import com.plint.domain.matching.service.ApplicationService;
import com.plint.domain.matching.service.ApplicationStageService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class ApplicationController {

    private final ApplicationService applicationService;
    private final ApplicationStageService applicationStageService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.MATCH_400_CONSENT_REQUIRED,
            ErrorCode.MATCH_400_PROFILE_REQUIRED,
            ErrorCode.MATCH_404_POST_NOT_FOUND,
            ErrorCode.MATCH_404_PROFILE_NOT_FOUND,
            ErrorCode.MATCH_409_POST_CLOSED,
            ErrorCode.MATCH_409_ALREADY_APPLIED,
            ErrorCode.TEAM_409_ALREADY_MEMBER})
    @Operation(summary = "지원하기 (MAT-11)",
            description = "submit false = 임시 저장(같은 역할 임시 저장이 있으면 고침), true = 제출(개인정보 동의 필수). "
                    + "profileId로 보낼 지원용 프로필을 고름(없으면 기본 프로필). 지원 시점 프로필을 저장하고, 제출하면 대표 관리자에게 NEW_APPLICANT 알림")
    @PostMapping("/job-posts/{postId}/applications")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ApplicationStatusResponse> apply(@AuthenticationPrincipal LoginUser loginUser,
                                                        @PathVariable Long postId,
                                                        @RequestBody ApplicationRequest request) {
        return ApiResponse.success(applicationService.apply(loginUser.id(), postId, request));
    }

    @ApiErrors({ErrorCode.MATCH_404_APPLICATION_NOT_FOUND,
            ErrorCode.MATCH_409_ALREADY_ACCEPTED})
    @Operation(summary = "지원 취소 (MAT-12)", description = "지원자 본인만. 지원서는 바로 삭제, 합격한 지원은 취소 못 함")
    @DeleteMapping("/applications/{applicationId}")
    public ApiResponse<Void> cancel(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long applicationId) {
        applicationService.cancel(loginUser.id(), applicationId);
        return ApiResponse.success();
    }

    @Operation(summary = "내 지원 현황 조회 (MAT-13)",
            description = "최근 순. action = PICK_INTERVIEW(면접 시간 고르기, until까지) / JOIN_TEAM(합격 초대 토큰)")
    @GetMapping("/me/applications")
    public ApiResponse<List<MyApplicationResponse>> mine(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.success(applicationService.mine(loginUser.id()));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.MATCH_404_POST_NOT_FOUND})
    @Operation(summary = "지원자 목록 조회 (MAT-14)", description = "팀 멤버 누구나. status 탭(기본 APPLIED), 먼저 낸 순")
    @GetMapping("/job-posts/{postId}/applications")
    public ApiResponse<ApplicantListResponse> applicants(@AuthenticationPrincipal LoginUser loginUser,
                                                         @PathVariable Long postId,
                                                         @RequestParam(required = false) String status) {
        return ApiResponse.success(applicationService.applicants(loginUser.id(), postId, status));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.MATCH_404_APPLICATION_NOT_FOUND})
    @Operation(summary = "지원서 상세 조회 (MAT-15)",
            description = "팀 멤버와 지원자 본인. email은 대표 관리자 · 본인에게만, notes는 팀에게만")
    @GetMapping("/applications/{applicationId}")
    public ApiResponse<ApplicationDetailResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                         @PathVariable Long applicationId) {
        return ApiResponse.success(applicationService.detail(loginUser.id(), applicationId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.MATCH_404_APPLICATION_NOT_FOUND,
            ErrorCode.MATCH_409_INVALID_STAGE})
    @Operation(summary = "지원 단계 변경 (MAT-16)",
            description = "대표 관리자만. 한 단계씩 앞으로만(APPLIED → DOC_PASSED → (면접 있는 공고만) INTERVIEW → ACCEPTED, "
                    + "면접 단계는 면접 시간을 연 뒤에만), "
                    + "어느 단계에서나 REJECTED. 합격하면 팀 초대(inviteId)를 만들고 지원자에게 APPLICATION_STAGE 알림. "
                    + "저장 뒤 지원자에게 단계 메일(합격은 초대 수락 링크 포함). 메일만 실패하면 단계는 바뀐 채 "
                    + "mailSent=false (\"단계는 변경되었으나 지원자 이메일 알림 발송에 실패했습니다.\")")
    @PatchMapping("/applications/{applicationId}/status")
    public ApiResponse<StageResponse> changeStage(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long applicationId,
                                                  @RequestBody StageRequest request) {
        return ApiResponse.success(applicationStageService.changeStage(loginUser.id(), applicationId,
                request == null ? null : request.status()));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.MATCH_404_APPLICATION_NOT_FOUND})
    @Operation(summary = "지원자 메모 남기기 (MAT-17)", description = "팀 멤버 누구나. 지원자에게는 보이지 않음")
    @PostMapping("/applications/{applicationId}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<NoteResponse> addNote(@AuthenticationPrincipal LoginUser loginUser,
                                             @PathVariable Long applicationId,
                                             @RequestBody NoteRequest request) {
        return ApiResponse.success(applicationService.addNote(loginUser.id(), applicationId,
                request == null ? null : request.body()));
    }
}
