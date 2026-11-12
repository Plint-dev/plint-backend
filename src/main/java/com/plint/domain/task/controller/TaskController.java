package com.plint.domain.task.controller;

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

import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.task.dto.TaskCreateRequest;
import com.plint.domain.task.dto.TaskCreateResponse;
import com.plint.domain.task.dto.TaskDetailResponse;
import com.plint.domain.task.dto.TaskListResponse;
import com.plint.domain.task.dto.TaskUpdateRequest;
import com.plint.domain.task.dto.TaskUpdateResponse;
import com.plint.domain.task.service.TaskGenerateService;
import com.plint.domain.task.service.TaskService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class TaskController {

    private final TaskService taskService;
    private final TaskGenerateService taskGenerateService;

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.TASK_409_ALREADY_GENERATED,
            ErrorCode.TASK_409_NO_DOCUMENT,
            ErrorCode.AI_409_ALREADY_RUNNING})
    @Operation(summary = "AI 첫 태스크 생성 (TSK-01)",
            description = "개발 직무만, 프로젝트당 한 번. 202 + jobId (AI 작업 상태 조회로 확인). "
                    + "AI는 내용 · 직무 · 예상 일수, 담당자 · 날짜는 코드 규칙으로 배치하고 기간은 미확정")
    @PostMapping("/projects/{projectId}/tasks/generate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<AnalyzeResponse> generate(@AuthenticationPrincipal LoginUser loginUser,
                                                 @PathVariable Long projectId) {
        return ApiResponse.success(taskGenerateService.start(loginUser.id(), projectId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "태스크 목록 조회 (TSK-02)",
            description = "개발 직무만. 요구사항별로 묶고 세부 태스크는 children. statuses에 BLOCKED를 넣으면 막힌 태스크")
    @GetMapping("/projects/{projectId}/tasks")
    public ApiResponse<TaskListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                              @PathVariable Long projectId,
                                              @RequestParam(defaultValue = "false") boolean mine,
                                              @RequestParam(required = false) List<String> roles,
                                              @RequestParam(required = false) List<String> statuses) {
        return ApiResponse.success(taskService.list(loginUser.id(), projectId, new TaskService.ListQuery(mine,
                roles == null ? List.of() : roles, statuses == null ? List.of() : statuses)));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TASK_400_ROLE_REQUIRED,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.TASK_409_NOT_GENERATED})
    @Operation(summary = "태스크 추가 (TSK-03)",
            description = "개발 직무만, AI 첫 태스크를 만든 뒤에만. parentId를 보내면 세부 태스크(T-08-1)")
    @PostMapping("/projects/{projectId}/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TaskCreateResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long projectId,
                                                  @RequestBody TaskCreateRequest request) {
        return ApiResponse.success(taskService.create(loginUser.id(), projectId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TASK_404_NOT_FOUND})
    @Operation(summary = "태스크 상세 조회 (TSK-04)",
            description = "개발 직무만. 연결 요구사항 · 바꾼 결정 · PR. canComplete = 연결 PR이 모두 머지됨")
    @GetMapping("/tasks/{taskId}")
    public ApiResponse<TaskDetailResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long taskId) {
        return ApiResponse.success(taskService.detail(loginUser.id(), taskId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TASK_400_ROLE_REQUIRED,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.TASK_404_NOT_FOUND,
            ErrorCode.TASK_409_PR_NOT_MERGED})
    @Operation(summary = "태스크 수정 (TSK-05)",
            description = "개발 직무만. 보낸 칸만 바뀌고 parentId에 null을 보내면 상위 태스크 해제. "
                    + "담당자가 바뀌면 TASK_ASSIGNED 알림")
    @PatchMapping("/tasks/{taskId}")
    public ApiResponse<TaskUpdateResponse> update(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long taskId,
                                                  @RequestBody TaskUpdateRequest request) {
        return ApiResponse.success(taskService.update(loginUser.id(), taskId, request));
    }
}
