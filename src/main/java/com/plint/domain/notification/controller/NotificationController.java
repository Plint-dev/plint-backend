package com.plint.domain.notification.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.notification.dto.NotificationListResponse;
import com.plint.domain.notification.dto.NotificationReadRequest;
import com.plint.domain.notification.dto.NotificationReadResponse;
import com.plint.domain.notification.service.NotificationService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/me/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_401_UNAUTHORIZED})
    @Operation(summary = "알림 목록 조회 (NOTI-01)",
            description = "내가 받은 알림 최신순. title은 알림 종류 · payload로 만들고, link(screen + 대상 id)로 화면 이동. "
                    + "projectName = 프로젝트 알림이면 그 프로젝트 이름, teamName = 팀 알림이면 그 팀 이름 "
                    + "(APPLICATION_STAGE는 지원한 팀 이름). 해당 없거나 삭제됐으면 null. "
                    + "배너 표시는 projectName ?? teamName. page는 1부터, size 최대 100")
    @GetMapping
    public ApiResponse<NotificationListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                      @RequestParam(defaultValue = "false") boolean unreadOnly,
                                                      @RequestParam(defaultValue = "1") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(notificationService.mine(loginUser.id(), unreadOnly, page, size));
    }

    @ApiErrors({ErrorCode.COMMON_401_UNAUTHORIZED})
    @Operation(summary = "알림 읽음 처리 (NOTI-02)",
            description = "ids의 내 알림을 읽음으로. ids를 비우거나 본문 없이 보내면 전부. 남의 알림 id는 무시")
    @PostMapping("/read")
    public ApiResponse<NotificationReadResponse> read(@AuthenticationPrincipal LoginUser loginUser,
                                                      @RequestBody(required = false) NotificationReadRequest request) {
        return ApiResponse.success(notificationService.read(loginUser.id(), request));
    }
}
