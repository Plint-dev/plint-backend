package com.plint.domain.invite.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.invite.dto.InviteAcceptResponse;
import com.plint.domain.invite.dto.InviteInfoResponse;
import com.plint.domain.invite.dto.InviteRemindResponse;
import com.plint.domain.invite.service.InviteService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/invites/{token}")
public class InviteController {

    private final InviteService inviteService;

    @ApiErrors({ErrorCode.INVITE_404_NOT_FOUND,
            ErrorCode.INVITE_410_EXPIRED})
    @Operation(summary = "초대 링크 정보 조회 (AUTH-10)", description = "로그인 없이 호출")
    @GetMapping
    public ApiResponse<InviteInfoResponse> getInfo(@PathVariable String token) {
        return ApiResponse.success(inviteService.getInfo(token));
    }

    @ApiErrors({ErrorCode.INVITE_403_EMAIL_MISMATCH,
            ErrorCode.INVITE_404_NOT_FOUND,
            ErrorCode.TEAM_409_ALREADY_MEMBER,
            ErrorCode.INVITE_410_EXPIRED})
    @Operation(summary = "초대 수락 (AUTH-11)", description = "승인 대기 멤버가 되고 대표 관리자에게 알림")
    @PostMapping("/accept")
    public ApiResponse<InviteAcceptResponse> accept(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable String token) {
        return ApiResponse.success(inviteService.accept(loginUser.id(), token));
    }

    @ApiErrors({ErrorCode.INVITE_404_NOT_FOUND,
            ErrorCode.INVITE_429_TOO_MANY_REQUESTS})
    @Operation(summary = "승인 요청 다시 보내기 (AUTH-12)", description = "1시간에 한 번")
    @PostMapping("/remind")
    public ApiResponse<InviteRemindResponse> remind(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable String token) {
        return ApiResponse.success(inviteService.remind(loginUser.id(), token));
    }
}
