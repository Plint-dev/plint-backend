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

import com.plint.domain.issue.dto.MyOpinionRequestResponse;
import com.plint.domain.issue.dto.OpinionCandidatesResponse;
import com.plint.domain.issue.dto.OpinionRequestCreateRequest;
import com.plint.domain.issue.dto.OpinionRequestCreateResponse;
import com.plint.domain.issue.dto.OpinionWriteRequest;
import com.plint.domain.issue.dto.OpinionWriteResponse;
import com.plint.domain.issue.service.OpinionCandidateService;
import com.plint.domain.issue.service.OpinionService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class OpinionController {

    private final OpinionService opinionService;
    private final OpinionCandidateService opinionCandidateService;

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.ISSUE_404_NOT_FOUND,
            ErrorCode.ISSUE_409_ALREADY_DECIDED})
    @Operation(summary = "의견 요청 대상 추천 (ISS-06)",
            description = "관리자만, 결정 전 이슈만. 본인을 뺀 팀원을 추천(이슈와 같은 분야, 없으면 맞는 직무) / 나머지로 나눔. "
                    + "이미 답한 사람(answered)은 각 목록 맨 아래")
    @GetMapping("/issues/{issueId}/opinion-candidates")
    public ApiResponse<OpinionCandidatesResponse> candidates(@AuthenticationPrincipal LoginUser loginUser,
                                                             @PathVariable Long issueId,
                                                             @RequestParam(required = false) String q) {
        return ApiResponse.success(opinionCandidateService.candidates(loginUser.id(), issueId, q));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.ISSUE_404_NOT_FOUND,
            ErrorCode.ISSUE_409_ALREADY_DECIDED})
    @Operation(summary = "의견 요청 보내기 (ISS-07)",
            description = "관리자만, 결정 전 이슈만. 받는 사람마다 빈 의견을 만들고 이슈는 REQUESTING, 받는 사람에게 알림")
    @PostMapping("/issues/{issueId}/opinion-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OpinionRequestCreateResponse> request(@AuthenticationPrincipal LoginUser loginUser,
                                                             @PathVariable Long issueId,
                                                             @RequestBody OpinionRequestCreateRequest request) {
        return ApiResponse.success(opinionService.request(loginUser.id(), issueId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "나에게 온 의견 요청 조회 (ISS-08)", description = "결정된 이슈는 빠짐. answered=false면 아직 안 쓴 것만")
    @GetMapping("/me/opinion-requests")
    public ApiResponse<List<MyOpinionRequestResponse>> mine(@AuthenticationPrincipal LoginUser loginUser,
                                                            @RequestParam(required = false) Long projectId,
                                                            @RequestParam(required = false) Boolean answered) {
        return ApiResponse.success(opinionService.mine(loginUser.id(), projectId, answered));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.ISSUE_403_NOT_REQUESTED,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.ISSUE_404_NOT_FOUND,
            ErrorCode.ISSUE_409_ALREADY_ANSWERED,
            ErrorCode.ISSUE_409_ALREADY_DECIDED})
    @Operation(summary = "의견 보내기 (ISS-09)", description = "의견 요청을 받은 사람만. 요청한 관리자에게 알림")
    @PostMapping("/issues/{issueId}/opinions")
    public ApiResponse<OpinionWriteResponse> answer(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable Long issueId,
                                                    @RequestBody OpinionWriteRequest request) {
        return ApiResponse.success(opinionService.answer(loginUser.id(), issueId, request.body()));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.ISSUE_404_NOT_FOUND,
            ErrorCode.OPINION_404_NOT_FOUND,
            ErrorCode.ISSUE_409_ALREADY_DECIDED})
    @Operation(summary = "의견 수정 (ISS-11)", description = "내가 쓴 의견만, 이슈가 결정되기 전까지")
    @PatchMapping("/opinions/{opinionId}")
    public ApiResponse<OpinionWriteResponse> edit(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long opinionId,
                                                  @RequestBody OpinionWriteRequest request) {
        return ApiResponse.success(opinionService.edit(loginUser.id(), opinionId, request.body()));
    }
}
