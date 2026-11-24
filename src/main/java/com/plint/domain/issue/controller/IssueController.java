package com.plint.domain.issue.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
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

import com.plint.domain.issue.dto.IssueCreateRequest;
import com.plint.domain.issue.dto.IssueCreateResponse;
import com.plint.domain.issue.dto.IssueDetailResponse;
import com.plint.domain.issue.dto.IssueListResponse;
import com.plint.domain.issue.dto.IssueOptionsResponse;
import com.plint.domain.issue.dto.IssueUpdateRequest;
import com.plint.domain.issue.dto.IssueUpdateResponse;
import com.plint.domain.issue.service.IssueOptionService;
import com.plint.domain.issue.service.IssueService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class IssueController {

    private final IssueService issueService;
    private final IssueOptionService issueOptionService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "이슈 목록 조회 (ISS-01)",
            description = "팀 멤버 누구나. tab PENDING(기본, 논의 · 의견 요청 중 · 보류) / DECIDED(승인 · 반려 · 반영 · 종료) / REQUESTING / MINE / REQUESTED_TO_ME / ALL, 결정 기한이 가까운 순. "
                    + "필터(issueType · detectType · severity · status · assignee)는 여러 값 가능 "
                    + "(?status=HELD&status=REQUESTING 또는 ?status=HELD,REQUESTING): 같은 필터 안은 OR, 필터끼리 AND. "
                    + "필터는 탭 안에서 더 좁히고 tabs 개수에도 같이 적용. "
                    + "issueType PLANNING / POLICY / DESIGN / DEV / QA, "
                    + "detectType CONTRADICTION / NUMERIC / PRIORITY / AMBIGUOUS / MISSING / INFEASIBLE / TEAM_RULE / LEGAL, "
                    + "severity HIGH / MEDIUM / LOW (직접 올린 이슈는 detectType · severity가 없어 이 필터에 안 걸림), "
                    + "status DISCUSSION / REQUESTING / HELD / APPROVED / REJECTED / APPLIED / CLOSED, "
                    + "assignee 담당자 userId · me(나) · none(담당자 없음). 담당자 후보는 멤버 목록 조회(TEAM-03). "
                    + "q 띄어쓰기로 나눈 낱말마다 제목 · 이슈 I-번호(I-02 · i2) · 걸린 요구사항 R-번호(R-01) 중 하나에 맞아야 함")
    @GetMapping("/projects/{projectId}/issues")
    public ApiResponse<IssueListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                               @PathVariable Long projectId,
                                               @RequestParam(defaultValue = "PENDING") String tab,
                                               @RequestParam(required = false) String source,
                                               @RequestParam(required = false) String q,
                                               @RequestParam(required = false) Long requirementId,
                                               @RequestParam(required = false) List<String> issueType,
                                               @RequestParam(required = false) List<String> detectType,
                                               @RequestParam(required = false) List<String> severity,
                                               @RequestParam(required = false) List<String> status,
                                               @RequestParam(required = false) List<String> assignee,
                                               @RequestParam(defaultValue = "1") int page,
                                               @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.success(issueService.list(loginUser.id(), projectId, new IssueService.ListQuery(tab,
                blankToNull(source), blankToNull(q), requirementId, issueType, detectType, severity, status, assignee,
                page, size)));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.DOC_409_NOT_LATEST_VERSION,
            ErrorCode.ISSUE_409_OPEN_ISSUE_EXISTS})
    @Operation(summary = "이슈 올리기 (ISS-02)",
            description = "팀 멤버 누구나. 담당자를 비우면 기본 담당자 규칙, 같은 요구사항에 진행 중 이슈가 있으면 409")
    @PostMapping("/projects/{projectId}/issues")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<IssueCreateResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long projectId,
                                                   @RequestBody IssueCreateRequest request) {
        return ApiResponse.success(issueService.create(loginUser.id(), projectId, request));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.ISSUE_404_NOT_FOUND})
    @Operation(summary = "이슈 상세 조회 (ISS-03)", description = "팀 멤버 누구나. permissions로 결정 · 의견 요청 · 의견 쓰기 버튼")
    @GetMapping("/issues/{issueId}")
    public ApiResponse<IssueDetailResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long issueId) {
        return ApiResponse.success(issueService.detail(loginUser.id(), issueId));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.ISSUE_404_NOT_FOUND})
    @Operation(summary = "AI 참고 선택지 조회 (ISS-05)",
            description = "팀 멤버 누구나. 처음 열면 만들기 시작해 GENERATING + jobId, 다 만들면 READY. "
                    + "실패하면 FAILED + jobId (AI 작업 다시 시도). 결정된 이슈는 새로 만들지 않음")
    @GetMapping("/issues/{issueId}/options")
    public ApiResponse<IssueOptionsResponse> options(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long issueId) {
        return ApiResponse.success(issueOptionService.options(loginUser.id(), issueId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.ISSUE_404_NOT_FOUND,
            ErrorCode.ISSUE_409_ALREADY_DECIDED})
    @Operation(summary = "이슈 담당자 · 기한 · 타입 변경 (ISS-04)", description = "관리자만, 결정 전 이슈만. 보낸 칸만 바뀜")
    @PatchMapping("/issues/{issueId}")
    public ApiResponse<IssueUpdateResponse> update(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long issueId,
                                                   @RequestBody IssueUpdateRequest request) {
        return ApiResponse.success(issueService.update(loginUser.id(), issueId, request));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
