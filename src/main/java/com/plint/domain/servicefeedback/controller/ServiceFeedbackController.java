package com.plint.domain.servicefeedback.controller;

import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.servicefeedback.dto.MyServiceFeedbackResponse;
import com.plint.domain.servicefeedback.dto.ServiceFeedbackAdminListResponse;
import com.plint.domain.servicefeedback.dto.ServiceFeedbackCreateRequest;
import com.plint.domain.servicefeedback.dto.ServiceFeedbackCreateResponse;
import com.plint.domain.servicefeedback.service.ServiceFeedbackService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

/**
 * Plint 서비스 피드백 (마이페이지 · 운영자 화면). 팀이 만드는 앱의 사용자 피드백(FEED)과는 다름
 */
@RestController
@RequiredArgsConstructor
public class ServiceFeedbackController {

    private final ServiceFeedbackService serviceFeedbackService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION})
    @Operation(summary = "Plint 피드백 보내기",
            description = "로그인한 사람 누구나. kind INCONVENIENT / BUG / SUGGESTION / ETC, content 2000자 이내")
    @PostMapping("/api/v1/service-feedbacks")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ServiceFeedbackCreateResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                             @Valid @RequestBody ServiceFeedbackCreateRequest request) {
        return ApiResponse.success(serviceFeedbackService.create(loginUser.id(), request));
    }

    @Operation(summary = "내가 보낸 Plint 피드백", description = "최근 50건, 최신순")
    @GetMapping("/api/v1/service-feedbacks/me")
    public ApiResponse<List<MyServiceFeedbackResponse>> mine(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.success(serviceFeedbackService.mine(loginUser.id()));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN})
    @Operation(summary = "운영자용 Plint 피드백 목록",
            description = "Plint 운영자(plint.service@gmail.com)만. sort LATEST(기본, 최신순) / OLDEST, "
                    + "kind INCONVENIENT / BUG / SUGGESTION / ETC (없으면 모두), email 작성자 이메일 일부(대소문자 무시), "
                    + "from · to 보낸 날짜(서울, yyyy-MM-dd, 둘 다 포함), page는 1부터 · size 기본 20 · 최대 20")
    @GetMapping("/api/v1/admin/service-feedbacks")
    public ApiResponse<ServiceFeedbackAdminListResponse> adminList(@AuthenticationPrincipal LoginUser loginUser,
                                                                   @RequestParam(defaultValue = "1") int page,
                                                                   @RequestParam(defaultValue = "20") int size,
                                                                   @RequestParam(required = false) String kind,
                                                                   @RequestParam(defaultValue = "LATEST") String sort,
                                                                   @RequestParam(required = false) String email,
                                                                   @RequestParam(required = false) LocalDate from,
                                                                   @RequestParam(required = false) LocalDate to) {
        return ApiResponse.success(
                serviceFeedbackService.adminList(loginUser.id(), page, size, kind, sort, email, from, to));
    }
}
