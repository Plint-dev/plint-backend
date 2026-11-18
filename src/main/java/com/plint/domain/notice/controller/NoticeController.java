package com.plint.domain.notice.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.notice.dto.NoticeAdminDetailResponse;
import com.plint.domain.notice.dto.NoticeCreateRequest;
import com.plint.domain.notice.dto.NoticeCreateResponse;
import com.plint.domain.notice.dto.NoticeDetailResponse;
import com.plint.domain.notice.dto.NoticeHiddenRequest;
import com.plint.domain.notice.dto.NoticeHiddenResponse;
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
            description = "Plint 운영자(plint.service@gmail.com)만. kind MAINTENANCE / UPDATE / NOTICE")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<NoticeCreateResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                    @Valid @RequestBody NoticeCreateRequest request) {
        return ApiResponse.success(noticeService.create(loginUser.id(), request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION})
    @Operation(summary = "관리자 공지 목록 (NOTICE-02)",
            description = "로그인한 사람 누구나(운영자도 같음). 숨긴 공지 빼고 최신순, page는 1부터 · size 기본 10 · 최대 10. isNew = 읽지 않았고 올린 지 7일 이내, "
                    + "newCount = 그런 공지 수")
    @GetMapping
    public ApiResponse<NoticeListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.success(noticeService.list(loginUser.id(), page, size));
    }

    @ApiErrors({ErrorCode.NOTICE_404_NOT_FOUND})
    @Operation(summary = "관리자 공지 상세 (NOTICE-03)", description = "로그인한 사람 누구나. 열면 그 공지만 읽음. 숨긴 공지는 운영자도 404 (운영자 화면은 NOTICE-08). "
                    + "updatedAt은 고친 적 없으면 null")
    @GetMapping("/{noticeId}")
    public ApiResponse<NoticeDetailResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable Long noticeId) {
        return ApiResponse.success(noticeService.detail(loginUser.id(), noticeId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.NOTICE_403_NOT_OPERATOR,
            ErrorCode.NOTICE_404_NOT_FOUND})
    @Operation(summary = "관리자 공지 수정 (NOTICE-04)",
            description = "Plint 운영자(plint.service@gmail.com)만. 본문은 올리기와 같음. 숨긴 공지도 가능. updatedAt이 바뀌고 "
                    + "숨김 상태 · 읽음 기록은 그대로. 응답은 운영자용 상세(NOTICE-08)와 같음")
    @PutMapping("/{noticeId}")
    public ApiResponse<NoticeAdminDetailResponse> update(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable Long noticeId,
                                                    @Valid @RequestBody NoticeCreateRequest request) {
        return ApiResponse.success(noticeService.update(loginUser.id(), noticeId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.NOTICE_403_NOT_OPERATOR,
            ErrorCode.NOTICE_404_NOT_FOUND})
    @Operation(summary = "관리자 공지 숨김 · 다시 보이기 (NOTICE-06)",
            description = "Plint 운영자만. hidden true면 사용자 목록 · N · 상세에서 빠지고 운영자 화면에는 남음, false면 다시 보임")
    @PatchMapping("/{noticeId}/hidden")
    public ApiResponse<NoticeHiddenResponse> updateHidden(@AuthenticationPrincipal LoginUser loginUser,
                                                          @PathVariable Long noticeId,
                                                          @Valid @RequestBody NoticeHiddenRequest request) {
        return ApiResponse.success(noticeService.updateHidden(loginUser.id(), noticeId, request.hidden()));
    }

    @ApiErrors({ErrorCode.NOTICE_403_NOT_OPERATOR,
            ErrorCode.NOTICE_404_NOT_FOUND})
    @Operation(summary = "관리자 공지 삭제 (NOTICE-05)",
            description = "Plint 운영자(plint.service@gmail.com)만. 운영자 화면에서도 사라지고 읽음 기록도 함께 삭제")
    @DeleteMapping("/{noticeId}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long noticeId) {
        noticeService.delete(loginUser.id(), noticeId);
        return ApiResponse.success();
    }
}
