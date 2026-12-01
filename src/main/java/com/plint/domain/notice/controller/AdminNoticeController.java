package com.plint.domain.notice.controller;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.notice.dto.NoticeAdminDetailResponse;
import com.plint.domain.notice.dto.NoticeAdminListResponse;
import com.plint.domain.notice.service.NoticeService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

/**
 * 운영자 화면용 관리자 공지 조회. 숨긴 공지도 보임
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/notices")
public class AdminNoticeController {

    private final NoticeService noticeService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.NOTICE_403_NOT_OPERATOR})
    @Operation(summary = "운영자용 공지 목록 (NOTICE-07)",
            description = "Plint 운영자(plint.service@gmail.com)만. 숨긴 공지 포함 최신순, page는 1부터 · size 기본 10 · 최대 10. "
                    + "keyword 제목 일부(대소문자 무시), kind MAINTENANCE / UPDATE / NOTICE, hidden true(숨김) / false(보임), "
                    + "from · to 올린 날짜(서울, yyyy-MM-dd, 둘 다 포함)")
    @GetMapping
    public ApiResponse<NoticeAdminListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                     @RequestParam(defaultValue = "1") int page,
                                                     @RequestParam(defaultValue = "10") int size,
                                                     @RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) String kind,
                                                     @RequestParam(required = false) Boolean hidden,
                                                     @RequestParam(required = false) LocalDate from,
                                                     @RequestParam(required = false) LocalDate to) {
        return ApiResponse.success(
                noticeService.adminList(loginUser.id(), page, size, keyword, kind, hidden, from, to));
    }

    @ApiErrors({ErrorCode.NOTICE_403_NOT_OPERATOR,
            ErrorCode.NOTICE_404_NOT_FOUND})
    @Operation(summary = "운영자용 공지 상세 (NOTICE-08)",
            description = "Plint 운영자만. 숨긴 공지 포함, content 포함 (수정 화면용). 읽음 처리 안 함")
    @GetMapping("/{noticeId}")
    public ApiResponse<NoticeAdminDetailResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                         @PathVariable Long noticeId) {
        return ApiResponse.success(noticeService.adminDetail(loginUser.id(), noticeId));
    }
}
