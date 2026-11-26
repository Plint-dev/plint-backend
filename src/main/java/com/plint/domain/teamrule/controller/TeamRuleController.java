package com.plint.domain.teamrule.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.teamrule.dto.RecheckStatusResponse;
import com.plint.domain.teamrule.dto.RuleRequest;
import com.plint.domain.teamrule.dto.RuleResponse;
import com.plint.domain.teamrule.dto.RuleSaveResponse;
import com.plint.domain.teamrule.service.TeamRuleService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class TeamRuleController {

    private final TeamRuleService teamRuleService;

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "팀 규칙 목록 조회 (RULE-01)", description = "멤버 누구나. 삭제한 규칙은 빼고, 규칙별 적용 프로젝트(allProjects · projects)와 위반 미결 이슈")
    @GetMapping("/teams/{teamId}/rules")
    public ApiResponse<List<RuleResponse>> list(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long teamId) {
        return ApiResponse.success(teamRuleService.list(loginUser.id(), teamId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.RULE_409_DUPLICATE})
    @Operation(summary = "팀 규칙 추가 (RULE-02)",
            description = "대표 관리자만. 같은 팀 · 삭제 안 된 규칙과 문장이 같으면(앞뒤 · 연속 공백 정리 후) 409. 적용 프로젝트는 allProjects(기본 true) 또는 "
                    + "projectIds(같은 팀 프로젝트, 1개 이상 · 아니면 400). 적용 프로젝트(분석이 끝난 최신 기획서)를 새 규칙으로 재검사 → recheckJobs (프로젝트별 작업)")
    @PostMapping("/teams/{teamId}/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RuleSaveResponse> create(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long teamId,
                                                @RequestBody RuleRequest request) {
        return ApiResponse.success(teamRuleService.create(loginUser.id(), teamId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.RULE_404_NOT_FOUND,
            ErrorCode.RULE_409_DUPLICATE})
    @Operation(summary = "팀 규칙 수정 · 켜고 끄기 (RULE-03)",
            description = "대표 관리자만. 고친 문장이 같은 팀의 다른 규칙과 같으면 409. 문장 · 분류를 고치거나 다시 켜면 적용 프로젝트를 재검사. 고치거나 끄면 "
                    + "담당자에게 RULE_CHANGED 알림 뒤 열린 위반 이슈를 CLOSED + RULE_CHANGED로 닫음 (closedIssues). "
                    + "적용 프로젝트(allProjects · projectIds)만 바꾸면 빠진 프로젝트의 위반만 닫고 새로 들어온 프로젝트만 재검사")
    @PatchMapping("/rules/{ruleId}")
    public ApiResponse<RuleSaveResponse> update(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long ruleId,
                                                @RequestBody RuleRequest request) {
        return ApiResponse.success(teamRuleService.update(loginUser.id(), ruleId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.RULE_404_NOT_FOUND})
    @Operation(summary = "팀 규칙 삭제 (RULE-04)",
            description = "대표 관리자만. 삭제 시각만 기록(이력 유지). 담당자에게 RULE_CHANGED 알림 뒤 열린 위반 이슈를 CLOSED + RULE_CHANGED로 닫음")
    @DeleteMapping("/rules/{ruleId}")
    public ApiResponse<RuleSaveResponse> delete(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long ruleId) {
        return ApiResponse.success(teamRuleService.delete(loginUser.id(), ruleId));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "팀 규칙 재검사 상태 (RULE-05)",
            description = "멤버 누구나. jobIds를 주면 그 작업들(이 팀 프로젝트의 RULE_RECHECK만), 없으면 진행 중(QUEUED · RUNNING)인 작업. "
                    + "issueCount는 그 작업이 만든 위반 이슈 수")
    @GetMapping("/teams/{teamId}/rules/rechecks")
    public ApiResponse<List<RecheckStatusResponse>> rechecks(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long teamId,
                                                     @RequestParam(required = false) List<Long> jobIds) {
        return ApiResponse.success(teamRuleService.rechecks(loginUser.id(), teamId, jobIds));
    }
}
