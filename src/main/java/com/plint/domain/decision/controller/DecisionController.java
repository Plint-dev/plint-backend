package com.plint.domain.decision.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.decision.dto.DecisionRequest;
import com.plint.domain.decision.dto.DecisionResponse;
import com.plint.domain.decision.service.DecisionService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class DecisionController {

    private final DecisionService decisionService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.ISSUE_403_CANNOT_DECIDE,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.ISSUE_404_NOT_FOUND,
            ErrorCode.ISSUE_409_ALREADY_DECIDED,
            ErrorCode.DOC_409_NOT_ANALYZED})
    @Operation(summary = "이슈 결정 (ISS-10)",
            description = "요구사항이 걸린 이슈는 관리자 기획자만, 안 걸린 이슈는 관리자 누구나. "
                    + "승인 + 요구사항이 걸린 이슈는 수정안(changes) 필수. 수정안은 바로 원문에 반영해 작은 버전(v2 → v2.1)을 "
                    + "만들고 이슈는 APPLIED (최신 버전 분석이 끝나야 함). 지금 문장과 같은 수정안은 문장을 그대로 두는 승인이라 "
                    + "버전 없이 이슈만 APPLIED. 보류한 이슈는 다시 결정할 수 있음")
    @PostMapping("/issues/{issueId}/decision")
    public ApiResponse<DecisionResponse> decide(@AuthenticationPrincipal LoginUser loginUser,
                                                @PathVariable Long issueId,
                                                @RequestBody DecisionRequest request) {
        return ApiResponse.success(decisionService.decide(loginUser.id(), issueId, request));
    }
}
