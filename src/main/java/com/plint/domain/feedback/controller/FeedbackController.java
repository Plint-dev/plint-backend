package com.plint.domain.feedback.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.feedback.dto.AppSearchResponse;
import com.plint.domain.feedback.dto.FeedbackFormRequest;
import com.plint.domain.feedback.dto.FeedbackListResponse;
import com.plint.domain.feedback.dto.FeedbackSettingsRequest;
import com.plint.domain.feedback.dto.FeedbackSettingsResponse;
import com.plint.domain.feedback.dto.FeedbackSettingsUpdateResponse;
import com.plint.domain.feedback.dto.FeedbackTopicsResponse;
import com.plint.domain.feedback.service.FeedbackFormService;
import com.plint.domain.feedback.service.FeedbackService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class FeedbackController {

    private final FeedbackService feedbackService;
    private final FeedbackFormService feedbackFormService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.FEEDBACK_404_TOPIC_NOT_FOUND})
    @Operation(summary = "피드백 목록 조회 (FDB-01)", description = "프로젝트 팀 멤버 누구나. 스팸 제외, 최근 순")
    @GetMapping("/projects/{projectId}/feedbacks")
    public ApiResponse<FeedbackListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long projectId,
                                                  @RequestParam(required = false) Long topicId,
                                                  @RequestParam(required = false) List<String> categories,
                                                  @RequestParam(required = false) List<String> sources,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.success(feedbackService.list(loginUser.id(), projectId, topicId, categories, sources,
                page, size));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "피드백 주제 조회 (FDB-02)", description = "프로젝트 팀 멤버 누구나. 건수 많은 순, 급증 여부 · AI 분류 진행 중 여부")
    @GetMapping("/projects/{projectId}/feedback/topics")
    public ApiResponse<FeedbackTopicsResponse> topics(@AuthenticationPrincipal LoginUser loginUser,
                                                      @PathVariable Long projectId) {
        return ApiResponse.success(feedbackService.topics(loginUser.id(), projectId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "피드백 설정 조회 (FDB-03)",
            description = "대표 관리자만. 처음 보면 공개 폼 링크를 만듦. 자동 수집은 매일 03:00 (지금은 앱스토어만, 구글 플레이는 후기능)")
    @GetMapping("/projects/{projectId}/feedback/settings")
    public ApiResponse<FeedbackSettingsResponse> settings(@AuthenticationPrincipal LoginUser loginUser,
                                                          @PathVariable Long projectId) {
        return ApiResponse.success(feedbackService.settings(loginUser.id(), projectId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.FEEDBACK_400_STORE_ID_REQUIRED,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "피드백 설정 변경 (FDB-04)",
            description = "대표 관리자만. 보낸 칸만 바뀜 (스토어 ID를 지우려면 빈 문자열). 자동 수집을 켜려면 앱스토어 앱 필요")
    @PatchMapping("/projects/{projectId}/feedback/settings")
    public ApiResponse<FeedbackSettingsUpdateResponse> updateSettings(@AuthenticationPrincipal LoginUser loginUser,
                                                                      @PathVariable Long projectId,
                                                                      @RequestBody FeedbackSettingsRequest request) {
        return ApiResponse.success(feedbackService.updateSettings(loginUser.id(), projectId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.FEEDBACK_503_APP_STORE_UNAVAILABLE})
    @Operation(summary = "앱스토어 앱 검색", description = "로그인한 사람 누구나. 한국 앱스토어에서 앱 이름으로 검색 (최대 10개)")
    @GetMapping("/feedback/app-store/search")
    public ApiResponse<List<AppSearchResponse>> searchApps(@RequestParam String q) {
        return ApiResponse.success(feedbackService.searchApps(q));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.FEEDBACK_403_FORM_CLOSED,
            ErrorCode.FEEDBACK_404_FORM_NOT_FOUND,
            ErrorCode.FEEDBACK_429_TOO_MANY_REQUESTS})
    @Operation(summary = "공개 폼으로 피드백 보내기 (FDB-05)", description = "로그인 없이. IP당 분당 5회. 5 ~ 2000자")
    @PostMapping("/public/forms/{slug}/feedbacks")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Void> submit(@PathVariable String slug, @RequestBody FeedbackFormRequest request,
                                    HttpServletRequest httpRequest) {
        feedbackFormService.submit(slug, request == null ? null : request.content(), httpRequest.getRemoteAddr());
        return ApiResponse.success();
    }
}
