package com.plint.domain.schedule.controller;

import java.time.LocalDate;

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

import com.plint.domain.schedule.dto.CalendarResponse;
import com.plint.domain.schedule.dto.EventIdResponse;
import com.plint.domain.schedule.dto.EventRequest;
import com.plint.domain.schedule.service.ScheduleService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class ScheduleController {

    private final ScheduleService scheduleService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.SCHEDULE_400_RANGE_TOO_LONG,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "캘린더 조회 (CAL-01)",
            description = "프로젝트 팀 멤버 누구나. 기간(최대 6개월)에 걸친 일정 · 기획서 버전 · 내 결정 기한 · 태스크. "
                    + "개인 일정은 만든 사람에게만, 결정 기한은 내가 담당인 결정 전 이슈만, 태스크는 개발 직무에게만")
    @GetMapping("/projects/{projectId}/calendar")
    public ApiResponse<CalendarResponse> calendar(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long projectId,
                                                  @RequestParam LocalDate from,
                                                  @RequestParam LocalDate to,
                                                  @RequestParam(defaultValue = "false") boolean myTasksOnly) {
        return ApiResponse.success(scheduleService.calendar(loginUser.id(), projectId, from, to, myTasksOnly));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND})
    @Operation(summary = "일정 추가 (CAL-02)",
            description = "프로젝트 팀 멤버 누구나. 시작 · 끝 시간을 둘 다 비우면 종일 일정, 시간은 5분 단위")
    @PostMapping("/projects/{projectId}/events")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<EventIdResponse> create(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long projectId,
                                               @RequestBody EventRequest request) {
        return ApiResponse.success(scheduleService.create(loginUser.id(), projectId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.SCHEDULE_404_EVENT_NOT_FOUND,
            ErrorCode.SCHEDULE_409_INTERVIEW_EVENT})
    @Operation(summary = "일정 수정 (CAL-03)",
            description = "만든 사람만. 보낸 칸만 바뀜, clearTime true면 종일 일정으로. 면접 자동 일정은 고칠 수 없음")
    @PatchMapping("/events/{eventId}")
    public ApiResponse<EventIdResponse> update(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long eventId,
                                               @RequestBody EventRequest request) {
        return ApiResponse.success(scheduleService.update(loginUser.id(), eventId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.SCHEDULE_404_EVENT_NOT_FOUND,
            ErrorCode.SCHEDULE_409_INTERVIEW_EVENT})
    @Operation(summary = "일정 삭제 (CAL-04)", description = "만든 사람만. 면접 자동 일정은 지울 수 없음")
    @DeleteMapping("/events/{eventId}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long eventId) {
        scheduleService.delete(loginUser.id(), eventId);
        return ApiResponse.success();
    }
}
