package com.plint.domain.github.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.github.dto.PullRequestLinkRequest;
import com.plint.domain.github.dto.PullRequestLinkResponse;
import com.plint.domain.github.dto.PullRequestResponse;
import com.plint.domain.github.service.PullRequestService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class PullRequestController {

    private final PullRequestService pullRequestService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.GITHUB_404_NOT_CONNECTED})
    @Operation(summary = "PR 목록 조회 (TSK-15)",
            description = "개발 직무만. 연결된 저장소의 PR (최근 바뀐 것 먼저). unlinked=true면 태스크에 연결 안 된 PR만. "
                    + "연결 안 된 PR에는 제목 · 브랜치와 가장 가까운 요구사항의 열린 태스크를 suggestedTask로 추천")
    @GetMapping("/projects/{projectId}/pull-requests")
    public ApiResponse<List<PullRequestResponse>> list(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long projectId,
                                                       @RequestParam(defaultValue = "false") boolean unlinked,
                                                       @RequestParam(required = false) String state) {
        return ApiResponse.success(pullRequestService.list(loginUser.id(), projectId, unlinked, state));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TASK_404_NOT_FOUND,
            ErrorCode.GITHUB_404_PR_NOT_FOUND,
            ErrorCode.TASK_409_PR_ALREADY_LINKED})
    @Operation(summary = "PR 직접 연결 (TSK-16)",
            description = "개발 직무만. 같은 프로젝트 저장소의 PR을 태스크에 MANUAL로 연결")
    @PostMapping("/tasks/{taskId}/pull-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PullRequestLinkResponse> link(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long taskId,
                                                     @RequestBody PullRequestLinkRequest request) {
        return ApiResponse.success(pullRequestService.link(loginUser.id(), taskId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TASK_404_NOT_FOUND,
            ErrorCode.TASK_404_PR_LINK_NOT_FOUND})
    @Operation(summary = "PR 연결 끊기 (TSK-17)", description = "개발 직무만. 자동 · 직접 연결 모두 끊을 수 있음")
    @DeleteMapping("/tasks/{taskId}/pull-requests/{prId}")
    public ApiResponse<Void> unlink(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long taskId,
                                    @PathVariable Long prId) {
        pullRequestService.unlink(loginUser.id(), taskId, prId);
        return ApiResponse.success();
    }
}
