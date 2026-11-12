package com.plint.domain.github.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.github.dto.GithubConnectRequest;
import com.plint.domain.github.dto.GithubStatusResponse;
import com.plint.domain.github.service.GithubRepoService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/projects/{projectId}/github")
public class GithubRepoController {

    private final GithubRepoService githubRepoService;

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "GitHub 연결 상태 조회 (TSK-12)",
            description = "개발 직무만. 프로젝트당 저장소 하나. 연결 안 됐으면 connected=false, 나머지 null")
    @GetMapping
    public ApiResponse<GithubStatusResponse> status(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable Long projectId) {
        return ApiResponse.success(githubRepoService.status(loginUser.id(), projectId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.GITHUB_400_AUTH_FAILED,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.GITHUB_404_REPO_NOT_FOUND,
            ErrorCode.GITHUB_503_NOT_CONFIGURED,
            ErrorCode.GITHUB_503_UNAVAILABLE})
    @Operation(summary = "GitHub 저장소 연결 (TSK-13)",
            description = "개발 직무만. 토큰으로 저장소를 확인하고 PR · 리뷰 · 체크 웹훅 등록. 토큰 · 웹훅 시크릿은 암호화 저장. "
                    + "이미 연결돼 있으면 새 저장소로 바꿈. 웹훅 등록에 실패해도 연결은 되고 webhookStatus=FAILED")
    @PutMapping
    public ApiResponse<GithubStatusResponse> connect(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long projectId,
                                                     @RequestBody GithubConnectRequest request) {
        return ApiResponse.success(githubRepoService.connect(loginUser.id(), projectId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.GITHUB_404_NOT_CONNECTED})
    @Operation(summary = "GitHub 연결 해제 (TSK-14)",
            description = "개발 직무만. 웹훅을 지우고 저장된 토큰을 삭제. 받은 PR 기록 · 태스크 연결은 남음")
    @DeleteMapping
    public ApiResponse<Void> disconnect(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long projectId) {
        githubRepoService.disconnect(loginUser.id(), projectId);
        return ApiResponse.success();
    }
}
