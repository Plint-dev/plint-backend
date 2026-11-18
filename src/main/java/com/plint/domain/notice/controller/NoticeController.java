package com.plint.domain.notice.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.notice.dto.NoticeCreateRequest;
import com.plint.domain.notice.dto.NoticeCreateResponse;
import com.plint.domain.notice.dto.NoticeDetailResponse;
import com.plint.domain.notice.dto.NoticeListResponse;
import com.plint.domain.notice.service.NoticeService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/notices")
public class NoticeController {

    private final NoticeService noticeService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.NOTICE_403_NOT_OPERATOR})
    @Operation(summary = "관리자 공지 올리기 (NOTICE-01)",
            description = "Plint 운영자(서버 설정 PLINT_OPERATOR_EMAILS의 이메일)만. kind MAINTENANCE / UPDATE / NOTICE")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<NoticeCreateResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                    @Valid @RequestBody NoticeCreateRequest request) {
        return ApiResponse.success(noticeService.create(loginUser.id(), request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION})
    @Operation(summary = "관리자 공지 목록 (NOTICE-02)",
            description = "로그인한 사람 누구나. 최신순, page는 1부터 · size 기본 10. isNew = 읽지 않았고 올린 지 7일 이내, "
                    + "newCount = 그런 공지 수")
    @GetMapping
    public ApiResponse<NoticeListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.success(noticeService.list(loginUser.id(), page, size));
    }

    @ApiErrors({ErrorCode.NOTICE_404_NOT_FOUND})
    @Operation(summary = "관리자 공지 상세 (NOTICE-03)", description = "로그인한 사람 누구나. 열면 그 공지만 읽음")
    @GetMapping("/{noticeId}")
    public ApiResponse<NoticeDetailResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable Long noticeId) {
        return ApiResponse.success(noticeService.detail(loginUser.id(), noticeId));
    }
}
