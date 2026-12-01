package com.plint.domain.matching.controller;

import java.time.LocalDate;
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

import com.plint.domain.matching.dto.JobPostDetailResponse;
import com.plint.domain.matching.dto.JobPostListResponse;
import com.plint.domain.matching.dto.JobPostReportAdminListResponse;
import com.plint.domain.matching.dto.JobPostReportRequest;
import com.plint.domain.matching.dto.JobPostReportResponse;
import com.plint.domain.matching.dto.JobPostRequest;
import com.plint.domain.matching.dto.JobPostStatusResponse;
import com.plint.domain.matching.dto.JobPostUpdateRequest;
import com.plint.domain.matching.dto.TeamJobPostResponse;
import com.plint.domain.matching.service.JobPostReportService;
import com.plint.domain.matching.service.JobPostService;
import com.plint.domain.matching.service.JobPostService.ListQuery;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class JobPostController {

    private final JobPostService jobPostService;
    private final JobPostReportService jobPostReportService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "모집 공고 작성 (MAT-01)",
            description = "대표 관리자만. publish false = 임시 저장(빈 칸 허용), true = 바로 올리기(제목 · 필수 칸 · 기술 스택 1개 이상 검사). "
                    + "제목은 60자 이하. 팀당 여러 공고를 동시에 올릴 수 있음")
    @PostMapping("/teams/{teamId}/job-posts")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<JobPostStatusResponse> create(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long teamId,
                                                     @RequestBody JobPostRequest request) {
        return ApiResponse.success(jobPostService.create(loginUser.id(), teamId, request));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER})
    @Operation(summary = "우리 팀 공고 조회 (MAT-02)", description = "팀 멤버 누구나. 임시 저장 포함, 게시 중 → 임시 저장 → 마감 순(그 안에서 최근 순), 단계별 지원자 수")
    @GetMapping("/teams/{teamId}/job-posts")
    public ApiResponse<List<TeamJobPostResponse>> teamPosts(@AuthenticationPrincipal LoginUser loginUser,
                                                            @PathVariable Long teamId) {
        return ApiResponse.success(jobPostService.teamPosts(loginUser.id(), teamId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION})
    @Operation(summary = "모집 공고 목록 조회 (MAT-03)",
            description = "모집 중이고 마감일이 지나지 않은 공고. q = 제목 · 팀 이름 검색. "
                    + "roles · skills · workTypes는 여러 개 가능, 비우면 거르지 않음. "
                    + "sort = latest(최신순, 기본) / oldest / views(조회순) / deadline / match(조건 많이 맞는 순)")
    @GetMapping("/job-posts")
    public ApiResponse<JobPostListResponse> list(@AuthenticationPrincipal LoginUser loginUser,
                                                 @RequestParam(required = false) String q,
                                                 @RequestParam(required = false) List<String> roles,
                                                 @RequestParam(required = false) List<String> skills,
                                                 @RequestParam(required = false) List<String> workTypes,
                                                 @RequestParam(required = false) String sort,
                                                 @RequestParam(defaultValue = "1") int page,
                                                 @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.success(jobPostService.list(loginUser.id(),
                new ListQuery(q, roles, skills, workTypes, sort, page, size)));
    }

    @ApiErrors({ErrorCode.MATCH_404_POST_NOT_FOUND})
    @Operation(summary = "모집 공고 상세 조회 (MAT-04)", description = "임시 저장한 공고는 그 팀 멤버만 볼 수 있음")
    @GetMapping("/job-posts/{postId}")
    public ApiResponse<JobPostDetailResponse> detail(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long postId) {
        return ApiResponse.success(jobPostService.detail(loginUser.id(), postId));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.MATCH_404_POST_NOT_FOUND,
            ErrorCode.MATCH_409_POST_CLOSED})
    @Operation(summary = "모집 공고 수정 · 마감 (MAT-05)",
            description = "대표 관리자만. 보낸 칸만 바뀜. status: OPEN(임시 저장 → 올리기) / CLOSED(마감). "
                    + "마감한 공고는 고칠 수 없고, 지원자가 있는 역할은 뺄 수 없음. 올린 공고는 제목(60자 이하) · 기술 스택 1개 이상 필수")
    @PatchMapping("/job-posts/{postId}")
    public ApiResponse<JobPostStatusResponse> update(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long postId,
                                                     @RequestBody JobPostUpdateRequest request) {
        return ApiResponse.success(jobPostService.update(loginUser.id(), postId, request));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.MATCH_404_POST_NOT_FOUND})
    @Operation(summary = "모집 공고 삭제 (MAT-06)", description = "대표 관리자만. 지원서 · 메모 · 면접 시간도 함께 삭제")
    @DeleteMapping("/job-posts/{postId}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long postId) {
        jobPostService.delete(loginUser.id(), postId);
        return ApiResponse.success();
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.MATCH_403_OWN_POST_REPORT,
            ErrorCode.MATCH_404_POST_NOT_FOUND,
            ErrorCode.MATCH_409_ALREADY_REPORTED})
    @Operation(summary = "모집 공고 신고 (MAT-26)",
            description = "로그인한 사람 누구나. reason은 선택(500자 이하). 같은 공고는 한 번만 신고할 수 있음(409), "
                    + "우리 팀 공고는 신고할 수 없음(403). 공고 팀에는 알리지 않음")
    @PostMapping("/job-posts/{postId}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<JobPostReportResponse> report(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long postId,
                                                     @RequestBody(required = false) JobPostReportRequest request) {
        return ApiResponse.success(jobPostReportService.report(loginUser.id(), postId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN})
    @Operation(summary = "운영자용 모집 공고 신고 목록",
            description = "Plint 운영자(plint.service@gmail.com)만. page는 1부터 · size 기본 20 · 최대 20. "
                    + "keyword 공고 제목 · 팀 이름 · 신고자 이메일 일부(대소문자 무시), status DRAFT / OPEN / CLOSED, "
                    + "from · to 신고 날짜(서울, yyyy-MM-dd, 둘 다 포함), sort LATEST(기본, 최신순) / MOST_REPORTED(공고 신고 수 많은 순). "
                    + "삭제한 공고의 신고는 공고와 함께 지워져 빠짐")
    @GetMapping("/admin/job-post-reports")
    public ApiResponse<JobPostReportAdminListResponse> adminReports(@AuthenticationPrincipal LoginUser loginUser,
                                                                    @RequestParam(defaultValue = "1") int page,
                                                                    @RequestParam(defaultValue = "20") int size,
                                                                    @RequestParam(required = false) String keyword,
                                                                    @RequestParam(required = false) String status,
                                                                    @RequestParam(required = false) LocalDate from,
                                                                    @RequestParam(required = false) LocalDate to,
                                                                    @RequestParam(defaultValue = "LATEST") String sort) {
        return ApiResponse.success(
                jobPostReportService.adminList(loginUser.id(), page, size, keyword, status, from, to, sort));
    }
}
