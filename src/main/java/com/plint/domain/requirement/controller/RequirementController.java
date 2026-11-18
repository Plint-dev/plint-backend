package com.plint.domain.requirement.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.requirement.dto.RequirementAddRequest;
import com.plint.domain.requirement.dto.RequirementAddResponse;
import com.plint.domain.requirement.dto.RequirementPrecheckRequest;
import com.plint.domain.requirement.dto.RequirementPrecheckResponse;
import com.plint.domain.requirement.service.RequirementAddService;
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
    private final RequirementAddService requirementAddService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "요구사항 목록 조회 (REQ-01)",
            description = "기획 직무만. 최신 버전 기준. q는 문장 · R-번호 (띄어쓰기는 AND), 최신 버전에서 빠진 요구사항은 change=DELETED일 때만. "
                    + "issue=WITH(미결 이슈 있음) / WITHOUT(없음), confirmed=false면 우선순위 AI 추천(미확정)만")
    @GetMapping("/projects/{projectId}/requirements")
    public ApiResponse<RequirementListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long projectId,
                                                     @RequestParam(required = false) String q,
                                                     @RequestParam(required = false) String field,
                                                     @RequestParam(required = false) String section,
                                                     @RequestParam(required = false) List<String> priority,
                                                     @RequestParam(required = false) List<String> change,
                                                     @RequestParam(required = false) String issue,
                                                     @RequestParam(required = false) Boolean confirmed,
                                                     @RequestParam(defaultValue = "docOrder") String sort,
                                                     @RequestParam(defaultValue = "1") int page,
                                                     @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.success(requirementQueryService.list(loginUser.id(), projectId,
                new RequirementQueryService.Query(blankToNull(q), blankToNull(field), blankToNull(section), priority,
                        change, blankToNull(issue), confirmed, sort, page, size)));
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

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.DOC_409_NOT_ANALYZED,
            ErrorCode.AI_502_FAILED})
    @Operation(summary = "요구사항 사전 충돌 검사 (REQ-05)",
            description = "기획 직무만 (관리자가 아니어도). 동기 호출. 새 문장을 임베딩해 최신 버전의 가까운 요구사항"
                    + "(유사도 0.5 이상 5개)과 AI 한 번으로 비교. 충돌이 아니면 with · reason은 null")
    @PostMapping("/projects/{projectId}/requirements/precheck")
    public ApiResponse<RequirementPrecheckResponse> precheck(@AuthenticationPrincipal LoginUser loginUser,
                                                             @PathVariable Long projectId,
                                                             @RequestBody RequirementPrecheckRequest request) {
        return ApiResponse.success(requirementAddService.precheck(loginUser.id(), projectId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.DOC_409_NOT_LATEST_VERSION,
            ErrorCode.DOC_409_NOT_ANALYZED,
            ErrorCode.REQ_409_CONFLICT,
            ErrorCode.REQ_409_CONTENT_CHANGED,
            ErrorCode.AI_502_FAILED})
    @Operation(summary = "원문에서 요구사항 추가 (REQ-04)",
            description = "기획 직무만 (관리자가 아니어도). 최신 버전 원문의 문장을 요구사항으로 추가. 사전 충돌 검사에서 "
                    + "충돌이면 409. 그날의 작은 버전에 들어가고 태스크 갱신안(REQ_ADDED)을 다시 만듦. "
                    + "contentRevision(필수)은 원문을 받은 버전 원문 조회(DOC-04) 값 그대로, 그 뒤 같은 날 결정으로 원문이 "
                    + "고쳐졌으면 409 REQ_409_CONTENT_CHANGED (다시 불러와서 위치를 다시 골라야 함). "
                    + "3초 안에 되돌릴 수 있음(undoUntil)")
    @PostMapping("/projects/{projectId}/requirements")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RequirementAddResponse> add(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long projectId,
                                                   @RequestBody RequirementAddRequest request) {
        return ApiResponse.success(requirementAddService.add(loginUser.id(), projectId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.REQ_404_NOT_FOUND,
            ErrorCode.REQ_409_UNDO_EXPIRED})
    @Operation(summary = "요구사항 추가 되돌리기 (REQ-06)",
            description = "기획 직무만. 원문에서 추가하고 3초 안에만. 그 버전에 다른 추가가 없으면 버전도 지움")
    @DeleteMapping("/requirements/{requirementId}")
    public ApiResponse<Void> undo(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long requirementId) {
        requirementAddService.undo(loginUser.id(), requirementId);
        return ApiResponse.success();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
