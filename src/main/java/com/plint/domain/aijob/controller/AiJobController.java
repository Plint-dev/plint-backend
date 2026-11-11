package com.plint.domain.aijob.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.aijob.dto.AiJobResponse;
import com.plint.domain.aijob.service.AiJobService;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/ai-jobs/{jobId}")
public class AiJobController {

    private final AiJobService aiJobService;

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.AI_404_JOB_NOT_FOUND,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "AI 작업 상태 조회 (DOC-08)", description = "프로젝트 팀 멤버. DONE 또는 FAILED가 될 때까지 2~3초마다 부름")
    @GetMapping
    public ApiResponse<AiJobResponse> get(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long jobId) {
        return ApiResponse.success(aiJobService.get(loginUser.id(), jobId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.AI_404_JOB_NOT_FOUND,
            ErrorCode.DOC_404_VERSION_NOT_FOUND,
            ErrorCode.ISSUE_404_NOT_FOUND,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.RULE_404_NOT_FOUND,
            ErrorCode.AI_409_ALREADY_RUNNING,
            ErrorCode.AI_409_NOT_FAILED,
            ErrorCode.DOC_409_ALREADY_ANALYZED,
            ErrorCode.DOC_409_EXTRACTION_REMAINING,
            ErrorCode.DOC_409_NOT_LATEST_VERSION,
            ErrorCode.ISSUE_409_ALREADY_DECIDED})
    @Operation(summary = "AI 작업 다시 시도 (DOC-09)", description = "실패한 작업만. 새 jobId로 202를 주고 비동기로 다시 진행")
    @PostMapping("/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<AnalyzeResponse> retry(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long jobId) {
        return ApiResponse.success(aiJobService.retry(loginUser.id(), jobId));
    }
}
