package com.plint.domain.matching.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.matching.dto.InterviewSelectResponse;
import com.plint.domain.matching.dto.InterviewSlotCreateResponse;
import com.plint.domain.matching.dto.InterviewSlotListResponse;
import com.plint.domain.matching.dto.InterviewSlotRequest;
import com.plint.domain.matching.service.InterviewService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class InterviewController {

    private final InterviewService interviewService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.MATCH_404_APPLICATION_NOT_FOUND,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.MATCH_409_INVALID_STAGE,
            ErrorCode.MATCH_409_SLOT_ALREADY_TAKEN})
    @Operation(summary = "면접 시간 열기 (MAT-18)",
            description = "대표 관리자만. 서류 합격 · 면접 단계 지원자에게. projectId = 헤더에서 고른 프로젝트 "
                    + "(지원자가 고르면 이 프로젝트에 면접 일정을 만들고, 이 프로젝트 팀 일정과 겹치면 warnings)")
    @PostMapping("/applications/{applicationId}/interview-slots")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<InterviewSlotCreateResponse> open(@AuthenticationPrincipal LoginUser loginUser,
                                                         @PathVariable Long applicationId,
                                                         @RequestBody InterviewSlotRequest request) {
        return ApiResponse.success(interviewService.open(loginUser.id(), applicationId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.MATCH_404_APPLICATION_NOT_FOUND})
    @Operation(summary = "고를 수 있는 면접 시간 조회 (MAT-19)", description = "지원자 본인만. 시작 시각이 지난 열린 시간은 EXPIRED")
    @GetMapping("/applications/{applicationId}/interview-slots")
    public ApiResponse<InterviewSlotListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long applicationId) {
        return ApiResponse.success(interviewService.list(loginUser.id(), applicationId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.MATCH_404_SLOT_NOT_FOUND,
            ErrorCode.MATCH_409_SLOT_ALREADY_TAKEN,
            ErrorCode.MATCH_409_INVALID_STAGE,
            ErrorCode.MATCH_410_SLOT_EXPIRED})
    @Operation(summary = "면접 시간 고르기 (MAT-20)",
            description = "지원자 본인만. 면접 확정(지원 단계 INTERVIEW), 시간을 연 프로젝트에 면접 일정 추가, "
                    + "대표 관리자에게 INTERVIEW_SELECTED 알림. 같은 지원서의 다른 시간은 EXPIRED")
    @PostMapping("/interview-slots/{slotId}/select")
    public ApiResponse<InterviewSelectResponse> select(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long slotId) {
        return ApiResponse.success(interviewService.select(loginUser.id(), slotId));
    }
}
