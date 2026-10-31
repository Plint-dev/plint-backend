package com.plint.domain.project.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.project.dto.HomeResponse;
import com.plint.domain.project.dto.ProjectSummaryResponse;
import com.plint.domain.project.service.ProjectService;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class ProjectController {

    private final ProjectService projectService;

    @Operation(summary = "프로젝트 목록 조회 (TEAM-19)", description = "최근에 만든 순, 각 프로젝트의 최신 기획서 버전")
    @GetMapping("/teams/{teamId}/projects")
    public ApiResponse<List<ProjectSummaryResponse>> getProjects(@AuthenticationPrincipal LoginUser loginUser,
                                                                 @PathVariable Long teamId) {
        return ApiResponse.success(projectService.getProjects(loginUser.id(), teamId));
    }

    @Operation(summary = "홈 조회 (TEAM-20)", description = "역할 · 직무에 해당하지 않는 칸은 null")
    @GetMapping("/projects/{projectId}/home")
    public ApiResponse<HomeResponse> getHome(@AuthenticationPrincipal LoginUser loginUser,
                                             @PathVariable Long projectId) {
        return ApiResponse.success(projectService.getHome(loginUser.id(), projectId));
    }
}
