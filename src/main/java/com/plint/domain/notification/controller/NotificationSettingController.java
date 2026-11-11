package com.plint.domain.notification.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.notification.dto.NotificationSettingsRequest;
import com.plint.domain.notification.dto.NotificationSettingsResponse;
import com.plint.domain.notification.service.NotificationSettingService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/teams/{teamId}/notification-settings")
public class NotificationSettingController {

    private final NotificationSettingService notificationSettingService;

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "알림 설정 조회 (TEAM-17)",
            description = "관리자 누구나. 저장한 적 없는 종류는 기본값(급한 것은 즉시, 나머지는 요약), 요약 시간 기본 09:00")
    @GetMapping
    public ApiResponse<NotificationSettingsResponse> get(@AuthenticationPrincipal LoginUser loginUser,
                                                         @PathVariable Long teamId) {
        return ApiResponse.success(notificationSettingService.get(loginUser.id(), teamId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.NOTIFICATION_400_LOCKED_TYPE,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "알림 설정 저장 (TEAM-18)",
            description = "관리자 누구나. items는 바꿀 종류만 보내도 됨(같은 종류 두 번 불가), 요약 시간 1~3개(중복 불가) · 안 보내면 그대로, "
                    + "dnd를 안 보내면 그대로 (보낼 때 enabled 필수)")
    @PutMapping
    public ApiResponse<Void> save(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long teamId,
                                  @RequestBody NotificationSettingsRequest request) {
        notificationSettingService.save(loginUser.id(), teamId, request);
        return ApiResponse.success();
    }
}
