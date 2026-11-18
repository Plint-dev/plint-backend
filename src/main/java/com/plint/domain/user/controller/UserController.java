package com.plint.domain.user.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.user.dto.MeResponse;
import com.plint.domain.user.service.UserService;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class UserController {

    private final UserService userService;

    @Operation(summary = "내 정보 조회 (AUTH-09)", description = "소속 팀별 역할 · 직무 · 보이는 메뉴. operator = Plint 운영자(관리자 공지 관리 가능)인지")
    @GetMapping("/me")
    public ApiResponse<MeResponse> getMe(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.success(userService.getMe(loginUser.id()));
    }
}
