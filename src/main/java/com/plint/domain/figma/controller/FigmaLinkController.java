package com.plint.domain.figma.controller;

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

import com.plint.domain.figma.dto.FigmaLinkIdResponse;
import com.plint.domain.figma.dto.FigmaLinkListResponse;
import com.plint.domain.figma.dto.FigmaLinkRequest;
import com.plint.domain.figma.dto.FigmaLinkResponse;
import com.plint.domain.figma.dto.FigmaPreviewRequest;
import com.plint.domain.figma.dto.FigmaPreviewResponse;
import com.plint.domain.figma.service.FigmaLinkService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class FigmaLinkController {

    private final FigmaLinkService figmaLinkService;

    @ApiErrors({ErrorCode.FIGMA_400_INVALID_URL,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "Figma 링크 확인 (FIG-01)",
            description = "프로젝트 팀 멤버 누구나. 저장하지 않고 종류 · 파일 이름 · 미리보기만 돌려줌 (링크 추가 창 자동 채움). "
                    + "공유가 막힌 파일은 previewable false")
    @PostMapping("/projects/{projectId}/figma-links/preview")
    public ApiResponse<FigmaPreviewResponse> preview(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long projectId,
                                                     @RequestBody FigmaPreviewRequest request) {
        return ApiResponse.success(figmaLinkService.preview(loginUser.id(), projectId,
                request == null ? null : request.url()));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "Figma 링크 목록 (FIG-02)",
            description = "프로젝트 팀 멤버 누구나. 최근 추가한 순. kind(DESIGN / PROTOTYPE / FIGJAM)와 이름 검색. "
                    + "counts는 검색어만 반영한 종류별 개수")
    @GetMapping("/projects/{projectId}/figma-links")
    public ApiResponse<FigmaLinkListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long projectId,
                                                   @RequestParam(required = false) String kind,
                                                   @RequestParam(required = false) String keyword) {
        return ApiResponse.success(figmaLinkService.list(loginUser.id(), projectId, kind, keyword));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.FIGMA_404_LINK_NOT_FOUND})
    @Operation(summary = "Figma 링크 보기 (FIG-03)", description = "프로젝트 팀 멤버 누구나. embedUrl을 iframe에 넣어 보여 줌")
    @GetMapping("/figma-links/{figmaLinkId}")
    public ApiResponse<FigmaLinkResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                 @PathVariable Long figmaLinkId) {
        return ApiResponse.success(figmaLinkService.detail(loginUser.id(), figmaLinkId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.FIGMA_400_INVALID_URL,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.FIGMA_409_DUPLICATED})
    @Operation(summary = "Figma 링크 추가 (FIG-04)",
            description = "프로젝트 팀 멤버 누구나. 이름을 비우면 피그마 파일 이름. 미리보기를 못 받아도 추가됨")
    @PostMapping("/projects/{projectId}/figma-links")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<FigmaLinkIdResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long projectId,
                                                   @RequestBody FigmaLinkRequest request) {
        return ApiResponse.success(figmaLinkService.create(loginUser.id(), projectId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.FIGMA_404_LINK_NOT_FOUND})
    @Operation(summary = "Figma 링크 이름 바꾸기 (FIG-05)", description = "추가한 사람 또는 팀 관리자. name만 씀")
    @PatchMapping("/figma-links/{figmaLinkId}")
    public ApiResponse<FigmaLinkIdResponse> rename(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long figmaLinkId,
                                                   @RequestBody FigmaLinkRequest request) {
        return ApiResponse.success(figmaLinkService.rename(loginUser.id(), figmaLinkId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.FIGMA_404_LINK_NOT_FOUND})
    @Operation(summary = "Figma 링크 삭제 (FIG-06)", description = "추가한 사람 또는 팀 관리자")
    @DeleteMapping("/figma-links/{figmaLinkId}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long figmaLinkId) {
        figmaLinkService.delete(loginUser.id(), figmaLinkId);
        return ApiResponse.success();
    }
}
