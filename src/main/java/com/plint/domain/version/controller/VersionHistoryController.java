package com.plint.domain.version.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.version.dto.VersionCompareResponse;
import com.plint.domain.version.dto.VersionTimelineResponse;
import com.plint.domain.version.service.VersionHistoryService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/projects/{projectId}")
public class VersionHistoryController {

    private final VersionHistoryService versionHistoryService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.DOC_400_INVALID_RANGE,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.DOC_404_VERSION_NOT_FOUND,
            ErrorCode.DOC_409_NOT_ANALYZED})
    @Operation(summary = "버전 비교 (DOC-14)",
            description = "기획 직무만. from 다음부터 to까지 분석이 끝난 버전마다 바로 앞 버전과의 요구사항 차이"
                    + "(MODIFIED · ADDED · DELETED). 단계마다 5줄까지, 나머지는 more (all=true면 전부). 결정으로 바뀐 줄은 decisionLabel")
    @GetMapping("/compare")
    public ApiResponse<VersionCompareResponse> compare(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long projectId,
                                                       @RequestParam Long from,
                                                       @RequestParam Long to,
                                                       @RequestParam(required = false) String kind,
                                                       @RequestParam(defaultValue = "false") boolean all) {
        return ApiResponse.success(versionHistoryService.compare(loginUser.id(), projectId, from, to, kind, all));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "버전 타임라인 조회 (DOC-15)",
            description = "기획 직무만. 분석이 끝난 버전(요구사항 수 · 미결 이슈 수)과 반영된 결정의 버전별 상태"
                    + "(APPLIED · KEPT · RECHECK · INVALID, 계산). 결정은 최근 먼저, page는 1부터 · size 기본 10")
    @GetMapping("/timeline")
    public ApiResponse<VersionTimelineResponse> timeline(@AuthenticationPrincipal LoginUser loginUser,
                                                         @PathVariable Long projectId,
                                                         @RequestParam(defaultValue = "1") int page,
                                                         @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.success(versionHistoryService.timeline(loginUser.id(), projectId, page, size));
    }
}
