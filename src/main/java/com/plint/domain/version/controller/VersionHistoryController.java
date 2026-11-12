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
                    + "(MODIFIED · ADDED · DELETED). 단계마다 5줄까지, 나머지는 more. 결정으로 바뀐 줄은 decisionLabel")
    @GetMapping("/compare")
    public ApiResponse<VersionCompareResponse> compare(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long projectId,
                                                       @RequestParam Long from,
                                                       @RequestParam Long to,
                                                       @RequestParam(required = false) String kind) {
        return ApiResponse.success(versionHistoryService.compare(loginUser.id(), projectId, from, to, kind));
    }
}
