package com.plint.domain.notification.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.notification.dto.HomeRequestsResponse;
import com.plint.domain.notification.service.HomeRequestService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/projects/{projectId}/home")
public class HomeRequestController {

    private final HomeRequestService homeRequestService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "홈 내 요청 건 조회 (NOTI-03)",
            description = "프로젝트 팀 멤버 누구나. 이 프로젝트에서 나에게 온 안 읽은 의견 요청 · 이슈 담당 지정 · 태스크 갱신안, "
                    + "최신순 size개(기본 5). 보기만 해서는 읽음이 안 되고, 열 때 알림 읽음(NOTI-02)에 notificationId를 보냄")
    @GetMapping("/requests")
    public ApiResponse<HomeRequestsResponse> mine(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long projectId,
                                                  @RequestParam(defaultValue = "5") int size) {
        return ApiResponse.success(homeRequestService.mine(loginUser.id(), projectId, size));
    }
}
