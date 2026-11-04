package com.plint.domain.team.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.team.dto.MemberRemoveResponse;
import com.plint.domain.team.dto.MemberResponse;
import com.plint.domain.team.dto.MemberRoleResponse;
import com.plint.domain.team.dto.MemberUpdateRequest;
import com.plint.domain.team.dto.MemberUpdateResponse;
import com.plint.domain.team.dto.OwnerTransferRequest;
import com.plint.domain.team.dto.OwnerTransferResponse;
import com.plint.domain.team.service.MemberService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/teams/{teamId}")
public class MemberController {

    private final MemberService memberService;

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "멤버 목록 조회 (TEAM-03)", description = "대표 관리자에게는 줄마다 actions · blocked를 함께 줌")
    @GetMapping("/members")
    public ApiResponse<List<MemberResponse>> list(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long teamId) {
        return ApiResponse.success(memberService.list(loginUser.id(), teamId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TEAM_404_MEMBER_NOT_FOUND,
            ErrorCode.TEAM_409_LAST_JOB_ADMIN})
    @Operation(summary = "멤버 직무 · 분야 수정 (TEAM-04)", description = "대표 관리자만. 보낸 칸만 바꿈")
    @PatchMapping("/members/{memberId}")
    public ApiResponse<MemberUpdateResponse> update(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable Long teamId, @PathVariable Long memberId,
                                                    @RequestBody MemberUpdateRequest request) {
        return ApiResponse.success(memberService.update(loginUser.id(), teamId, memberId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TEAM_404_MEMBER_NOT_FOUND})
    @Operation(summary = "관리자로 지정 (TEAM-05)", description = "대표 관리자만")
    @PutMapping("/members/{memberId}/admin")
    public ApiResponse<MemberRoleResponse> grantAdmin(@AuthenticationPrincipal LoginUser loginUser,
                                                      @PathVariable Long teamId, @PathVariable Long memberId) {
        return ApiResponse.success(memberService.grantAdmin(loginUser.id(), teamId, memberId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TEAM_404_MEMBER_NOT_FOUND,
            ErrorCode.TEAM_409_CANNOT_REVOKE_OWNER,
            ErrorCode.TEAM_409_LAST_JOB_ADMIN})
    @Operation(summary = "관리자 해제 (TEAM-06)", description = "대표 관리자만. 대표 · 직무의 마지막 관리자는 해제 불가")
    @DeleteMapping("/members/{memberId}/admin")
    public ApiResponse<MemberRoleResponse> revokeAdmin(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long teamId, @PathVariable Long memberId) {
        return ApiResponse.success(memberService.revokeAdmin(loginUser.id(), teamId, memberId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TEAM_404_MEMBER_NOT_FOUND,
            ErrorCode.TEAM_409_TARGET_NOT_ADMIN})
    @Operation(summary = "대표 관리자 위임 (TEAM-07)", description = "대표 관리자만. 관리자에게만 넘길 수 있음")
    @PostMapping("/owner")
    public ApiResponse<OwnerTransferResponse> transferOwner(@AuthenticationPrincipal LoginUser loginUser,
                                                            @PathVariable Long teamId,
                                                            @Valid @RequestBody OwnerTransferRequest request) {
        return ApiResponse.success(memberService.transferOwner(loginUser.id(), teamId, request.memberId()));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TEAM_409_LAST_JOB_ADMIN,
            ErrorCode.TEAM_409_OWNER_MUST_TRANSFER})
    @Operation(summary = "팀 나가기 (TEAM-09)", description = "대표는 위임 후, 직무의 마지막 관리자는 나갈 수 없음")
    @DeleteMapping("/members/me")
    public ApiResponse<Void> leave(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long teamId) {
        memberService.leave(loginUser.id(), teamId);
        return ApiResponse.success();
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TEAM_404_MEMBER_NOT_FOUND,
            ErrorCode.TEAM_409_LAST_JOB_ADMIN,
            ErrorCode.TEAM_409_OWNER_MUST_TRANSFER})
    @Operation(summary = "팀에서 내보내기 (TEAM-08)", description = "대표 관리자만. 맡던 결정 전 이슈 · 진행 중 태스크의 담당자를 비움")
    @DeleteMapping("/members/{memberId}")
    public ApiResponse<MemberRemoveResponse> remove(@AuthenticationPrincipal LoginUser loginUser,
                                                    @PathVariable Long teamId, @PathVariable Long memberId) {
        return ApiResponse.success(memberService.remove(loginUser.id(), teamId, memberId));
    }
}
