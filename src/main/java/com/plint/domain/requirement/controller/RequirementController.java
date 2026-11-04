package com.plint.domain.requirement.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.requirement.dto.PriorityUpdateRequest;
import com.plint.domain.requirement.dto.PriorityUpdateResponse;
import com.plint.domain.requirement.dto.RequirementDetailResponse;
import com.plint.domain.requirement.dto.RequirementListResponse;
import com.plint.domain.requirement.dto.RequirementSearchResponse;
import com.plint.domain.requirement.service.RequirementPriorityService;
import com.plint.domain.requirement.service.RequirementQueryService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class RequirementController {

    private final RequirementQueryService requirementQueryService;
    private final RequirementPriorityService requirementPriorityService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "요구사항 목록 조회 (REQ-01)",
            description = "기획 직무만. 최신 버전 기준. q는 문장 · R-번호 (띄어쓰기는 AND), 최신 버전에서 빠진 요구사항은 change=DELETED일 때만")
    @GetMapping("/projects/{projectId}/requirements")
    public ApiResponse<RequirementListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long projectId,
                                                     @RequestParam(required = false) String q,
                                                     @RequestParam(required = false) String field,
                                                     @RequestParam(required = false) String section,
                                                     @RequestParam(required = false) List<String> priority,
                                                     @RequestParam(required = false) List<String> change,
                                                     @RequestParam(defaultValue = "docOrder") String sort,
                                                     @RequestParam(defaultValue = "1") int page,
                                                     @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.success(requirementQueryService.list(loginUser.id(), projectId,
                new RequirementQueryService.Query(blankToNull(q), blankToNull(field), blankToNull(section), priority,
                        change, sort, page, size)));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "요구사항 검색 (ISS-12)", description = "이슈 올릴 때 연결용. 직무와 상관없이 팀 멤버 누구나, q는 문장 · R-번호")
    @GetMapping("/projects/{projectId}/requirements/search")
    public ApiResponse<RequirementSearchResponse> search(@AuthenticationPrincipal LoginUser loginUser,
                                                         @PathVariable Long projectId,
                                                         @RequestParam(required = false) String q) {
        return ApiResponse.success(requirementQueryService.search(loginUser.id(), projectId, q));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.REQ_404_NOT_FOUND})
    @Operation(summary = "요구사항 상세 조회 (REQ-02)", description = "기획 직무만. 지금 문장 · 직전 문장 · 바꾼 결정 · 섹션 · 미결 이슈")
    @GetMapping("/requirements/{requirementId}")
    public ApiResponse<RequirementDetailResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                         @PathVariable Long requirementId) {
        return ApiResponse.success(requirementQueryService.detail(loginUser.id(), requirementId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.REQ_404_NOT_FOUND})
    @Operation(summary = "요구사항 우선순위 변경 (REQ-03)",
            description = "관리자 기획자만. MUST / SHOULD / COULD / EXCLUDED, 고르면 AI 추천이 확정값이 됨")
    @PatchMapping("/requirements/{requirementId}")
    public ApiResponse<PriorityUpdateResponse> updatePriority(@AuthenticationPrincipal LoginUser loginUser,
                                                              @PathVariable Long requirementId,
                                                              @Valid @RequestBody PriorityUpdateRequest request) {
        return ApiResponse.success(requirementPriorityService.update(loginUser.id(), requirementId, request.priority()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
