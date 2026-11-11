package com.plint.domain.invite.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.invite.dto.TeamInviteApproveResponse;
import com.plint.domain.invite.dto.TeamInviteCreateRequest;
import com.plint.domain.invite.dto.TeamInviteCreateResponse;
import com.plint.domain.invite.dto.TeamInviteRejectResponse;
import com.plint.domain.invite.dto.TeamInviteResendResponse;
import com.plint.domain.invite.dto.TeamInviteResponse;
import com.plint.domain.invite.service.TeamInviteService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/teams/{teamId}/invites")
public class TeamInviteController {

    private final TeamInviteService teamInviteService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.INVITE_409_PENDING,
            ErrorCode.TEAM_409_ALREADY_MEMBER,
            ErrorCode.INVITE_503_MAIL_SEND_FAILED})
    @Operation(summary = "멤버 초대 (TEAM-11)", description = "대표 관리자만. email을 비우면 링크만 만듦")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TeamInviteCreateResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                        @PathVariable Long teamId,
                                                        @Valid @RequestBody TeamInviteCreateRequest request) {
        return ApiResponse.success(teamInviteService.create(loginUser.id(), teamId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "초대 중 목록 조회 (TEAM-12)", description = "대표 관리자만")
    @GetMapping
    public ApiResponse<List<TeamInviteResponse>> list(@AuthenticationPrincipal LoginUser loginUser,
                                                      @PathVariable Long teamId) {
        return ApiResponse.success(teamInviteService.list(loginUser.id(), teamId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.INVITE_404_NOT_FOUND,
            ErrorCode.INVITE_409_ALREADY_ACCEPTED,
            ErrorCode.INVITE_503_MAIL_SEND_FAILED})
    @Operation(summary = "초대 다시 보내기 (TEAM-13)", description = "대표 관리자만. 만료일 다시 3일")
    @PostMapping("/{inviteId}/resend")
    public ApiResponse<TeamInviteResendResponse> resend(@AuthenticationPrincipal LoginUser loginUser,
                                                        @PathVariable Long teamId, @PathVariable Long inviteId) {
        return ApiResponse.success(teamInviteService.resend(loginUser.id(), teamId, inviteId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.INVITE_404_NOT_FOUND,
            ErrorCode.INVITE_409_ALREADY_ACCEPTED})
    @Operation(summary = "초대 취소 · 삭제 (TEAM-14)", description = "대표 관리자만. 수락 전 · 만료된 초대")
    @DeleteMapping("/{inviteId}")
    public ApiResponse<Void> cancel(@AuthenticationPrincipal LoginUser loginUser,
                                    @PathVariable Long teamId, @PathVariable Long inviteId) {
        teamInviteService.cancel(loginUser.id(), teamId, inviteId);
        return ApiResponse.success();
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.INVITE_404_NOT_FOUND,
            ErrorCode.INVITE_409_NOT_ACCEPTED})
    @Operation(summary = "승인 대기 멤버 승인 (TEAM-15)",
            description = "대표 관리자만. 승인되면 본인에게 승인 메일 (메일이 실패해도 승인은 그대로)")
    @PostMapping("/{inviteId}/approve")
    public ApiResponse<TeamInviteApproveResponse> approve(@AuthenticationPrincipal LoginUser loginUser,
                                                          @PathVariable Long teamId, @PathVariable Long inviteId) {
        return ApiResponse.success(teamInviteService.approve(loginUser.id(), teamId, inviteId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.INVITE_404_NOT_FOUND,
            ErrorCode.INVITE_409_NOT_ACCEPTED})
    @Operation(summary = "승인 대기 멤버 거절 (TEAM-16)", description = "대표 관리자만")
    @PostMapping("/{inviteId}/reject")
    public ApiResponse<TeamInviteRejectResponse> reject(@AuthenticationPrincipal LoginUser loginUser,
                                                        @PathVariable Long teamId, @PathVariable Long inviteId) {
        return ApiResponse.success(teamInviteService.reject(loginUser.id(), teamId, inviteId));
    }
}
