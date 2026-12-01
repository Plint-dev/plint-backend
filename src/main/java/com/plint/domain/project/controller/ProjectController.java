package com.plint.domain.project.controller;

import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.plint.domain.document.dto.ProjectCreateResponse;
import com.plint.domain.document.dto.VersionSummaryResponse;
import com.plint.domain.document.service.DocumentQueryService;
import com.plint.domain.document.service.ProjectCreateService;
import com.plint.domain.project.dto.EmptyProjectCreateRequest;
import com.plint.domain.project.dto.HomeResponse;
import com.plint.domain.project.dto.HomeStatsResponse;
import com.plint.domain.project.dto.ProjectHiddenResponse;
import com.plint.domain.project.dto.ProjectNameConfirmRequest;
import com.plint.domain.project.dto.ProjectRenameRequest;
import com.plint.domain.project.dto.ProjectRenameResponse;
import com.plint.domain.project.dto.ProjectSummaryResponse;
import com.plint.domain.project.service.HomeStatsService;
import com.plint.domain.project.service.ProjectManageService;
import com.plint.domain.project.service.ProjectService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class ProjectController {

    private final ProjectService projectService;
    private final HomeStatsService homeStatsService;
    private final ProjectManageService projectManageService;
    private final ProjectCreateService projectCreateService;
    private final DocumentQueryService documentQueryService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.FILE_413_TOO_LARGE,
            ErrorCode.FILE_415_NOT_PDF,
            ErrorCode.DOC_422_PDF_ENCRYPTED,
            ErrorCode.DOC_422_PDF_NO_TEXT})
    @Operation(summary = "프로젝트 만들기 · 첫 기획서 올리기 (DOC-01)",
            description = "관리자 기획자만. form-data로 name과 file(PDF, 50MB 이하) 또는 text 중 하나. "
                    + "PDF 표 · 2단이나 붙여넣은 글의 표가 풀린 구간이 있으면 next=EXTRACTION_CHECK")
    @PostMapping(value = "/teams/{teamId}/projects", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProjectCreateResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long teamId,
                                                     @RequestParam String name,
                                                     @RequestPart(required = false) MultipartFile file,
                                                     @RequestParam(required = false) String text) {
        return ApiResponse.success(projectCreateService.create(loginUser.id(), teamId, name, file, text));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_409_NAME_DUPLICATED})
    @Operation(summary = "기획서 없이 프로젝트 만들기",
            description = "관리자 기획자만. 이름(1~100자)만 받고 latestVersion은 null. 첫 기획서는 새 버전 올리기(DOC-02)로 올리면 v1. "
                    + "같은 팀에 같은 이름(대소문자 무시, 숨긴 프로젝트 포함)이 있으면 PROJECT_409_NAME_DUPLICATED")
    @PostMapping("/teams/{teamId}/projects/empty")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProjectSummaryResponse> createEmpty(@AuthenticationPrincipal LoginUser loginUser,
                                                           @PathVariable Long teamId,
                                                           @Valid @RequestBody EmptyProjectCreateRequest request) {
        return ApiResponse.success(projectCreateService.createEmpty(loginUser.id(), teamId, request.name()));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "프로젝트 목록 조회 (TEAM-19)",
            description = "최근에 만든 순, 각 프로젝트의 최신 기획서 버전. 숨긴 프로젝트는 includeHidden=true일 때만 (hidden=true)")
    @GetMapping("/teams/{teamId}/projects")
    public ApiResponse<List<ProjectSummaryResponse>> getProjects(@AuthenticationPrincipal LoginUser loginUser,
                                                                 @PathVariable Long teamId,
                                                                 @RequestParam(defaultValue = "false")
                                                                 boolean includeHidden) {
        return ApiResponse.success(projectService.getProjects(loginUser.id(), teamId, includeHidden));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.PROJECT_409_NAME_DUPLICATED})
    @Operation(summary = "프로젝트 이름 바꾸기",
            description = "관리자 기획자만. 1~100자, 앞뒤 공백은 지움. 같은 팀에 같은 이름(대소문자 무시, 숨긴 프로젝트 포함)이 "
                    + "있으면 PROJECT_409_NAME_DUPLICATED. 숨긴 프로젝트도 바꿀 수 있음")
    @PatchMapping("/projects/{projectId}")
    public ApiResponse<ProjectRenameResponse> rename(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long projectId,
                                                     @Valid @RequestBody ProjectRenameRequest request) {
        return ApiResponse.success(projectManageService.rename(loginUser.id(), projectId, request.name()));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.PROJECT_409_ALREADY_HIDDEN})
    @Operation(summary = "프로젝트 숨김",
            description = "관리자 기획자만. 숨긴 프로젝트는 목록 · 집계에서 빠지고 읽기만 됨 (바꾸는 요청은 PROJECT_409_HIDDEN), "
                    + "알림 · GitHub 웹훅 · 피드백 자동 수집 멈춤")
    @PutMapping("/projects/{projectId}/hidden")
    public ApiResponse<ProjectHiddenResponse> hide(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long projectId) {
        return ApiResponse.success(projectManageService.hide(loginUser.id(), projectId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.PROJECT_409_NOT_HIDDEN})
    @Operation(summary = "프로젝트 숨김 해제", description = "관리자 기획자만")
    @DeleteMapping("/projects/{projectId}/hidden")
    public ApiResponse<ProjectHiddenResponse> unhide(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long projectId) {
        return ApiResponse.success(projectManageService.unhide(loginUser.id(), projectId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.PROJECT_400_NAME_MISMATCH})
    @Operation(summary = "프로젝트 삭제",
            description = "관리자 기획자만. 프로젝트 이름을 그대로 보내야 삭제 (앞뒤 공백 무시). 화면에서는 되돌릴 수 없음 (soft delete)")
    @DeleteMapping("/projects/{projectId}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal LoginUser loginUser,
                                    @PathVariable Long projectId,
                                    @Valid @RequestBody ProjectNameConfirmRequest request) {
        projectManageService.delete(loginUser.id(), projectId, request.name());
        return ApiResponse.success();
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "홈 조회 (TEAM-20)", description = "역할 · 직무에 해당하지 않는 칸은 null")
    @GetMapping("/projects/{projectId}/home")
    public ApiResponse<HomeResponse> getHome(@AuthenticationPrincipal LoginUser loginUser,
                                             @PathVariable Long projectId) {
        return ApiResponse.success(projectService.getHome(loginUser.id(), projectId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "홈 대시보드 통계 (TEAM-21)",
            description = "프로젝트 팀 멤버 누구나. date가 든 주(월~일, 기본 이번 주)의 팀 전체 날짜별 새 이슈 수와 "
                    + "고른 프로젝트의 날짜별 새 이슈 · 해결 수, 지난주 합계")
    @GetMapping("/projects/{projectId}/home/stats")
    public ApiResponse<HomeStatsResponse> getHomeStats(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long projectId,
                                                       @RequestParam(required = false)
                                                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(homeStatsService.stats(loginUser.id(), projectId, date));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "버전 목록 조회 (DOC-03)", description = "프로젝트 팀 멤버 누구나. 최신순, 새 버전 확인이 남은 버전은 selectable false")
    @GetMapping("/projects/{projectId}/versions")
    public ApiResponse<List<VersionSummaryResponse>> getVersions(@AuthenticationPrincipal LoginUser loginUser,
                                                                 @PathVariable Long projectId) {
        return ApiResponse.success(documentQueryService.versions(loginUser.id(), projectId));
    }
}
