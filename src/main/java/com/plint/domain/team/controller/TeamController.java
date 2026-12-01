package com.plint.domain.team.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.plint.domain.team.dto.TeamCreateRequest;
import com.plint.domain.team.dto.TeamCreateResponse;
import com.plint.domain.team.dto.TeamNameConfirmRequest;
import com.plint.domain.team.dto.TeamResponse;
import com.plint.domain.team.dto.TeamUpdateResponse;
import com.plint.domain.team.service.TeamDisbandService;
import com.plint.domain.team.service.TeamService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/teams")
public class TeamController {

    private final TeamService teamService;
    private final TeamDisbandService teamDisbandService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_400_PUBLIC_EMAIL_DOMAIN})
    @Operation(summary = "팀 만들기 (TEAM-01)",
            description = "만든 사람이 대표 관리자. 이름 · 직무를 비우면 \"이름의 팀\" · 기획. 팀 도메인은 선택 (공용 메일 도메인 불가)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TeamCreateResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                  @Valid @RequestBody TeamCreateRequest request) {
        return ApiResponse.success(teamService.create(loginUser.id(), request));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "팀 정보 조회 (TEAM-02)")
    @GetMapping("/{teamId}")
    public ApiResponse<TeamResponse> get(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long teamId) {
        return ApiResponse.success(teamService.get(loginUser.id(), teamId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_400_INVALID_LOGO,
            ErrorCode.TEAM_400_INVALID_BRAND_COLOR,
            ErrorCode.TEAM_400_PUBLIC_EMAIL_DOMAIN,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "팀 이름 · 로고 · 도메인 · 회사 색상 변경 (TEAM-10)",
            description = "대표 관리자만. 보낸 칸만 바꿈. emailDomain · brandColor를 빈 값으로 보내면 비움(기본 색). "
                    + "logo는 PNG · JPG · WEBP 5MB 이하 (파일 내용으로 확인), 응답의 logoUrl은 1시간 동안 열리는 링크")
    @PatchMapping(value = "/{teamId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<TeamUpdateResponse> update(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long teamId,
                                                  @RequestParam(required = false) String name,
                                                  @RequestPart(required = false) MultipartFile logo,
                                                  @RequestParam(required = false) Boolean removeLogo,
                                                  @RequestParam(required = false) String emailDomain,
                                                  @RequestParam(required = false) String brandColor) {
        return ApiResponse.success(
                teamService.update(loginUser.id(), teamId, name, logo, removeLogo, emailDomain, brandColor));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TEAM_400_NAME_MISMATCH})
    @Operation(summary = "팀 해체",
            description = "대표 관리자만. 팀 이름을 그대로 보내야 해체 (앞뒤 공백 무시). 멤버 전원에게 알림, "
                    + "진행 중인 초대는 취소 · 모집 공고는 마감. 화면에서는 되돌릴 수 없음 (soft delete)")
    @DeleteMapping("/{teamId}")
    public ApiResponse<Void> disband(@AuthenticationPrincipal LoginUser loginUser,
                                     @PathVariable Long teamId,
                                     @Valid @RequestBody TeamNameConfirmRequest request) {
        teamDisbandService.disband(loginUser.id(), teamId, request.name());
        return ApiResponse.success();
    }
}
