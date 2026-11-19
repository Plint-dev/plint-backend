package com.plint.domain.document.controller;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

import com.plint.domain.document.dto.AnalyzeRequest;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.document.dto.ReviewResponse;
import com.plint.domain.document.dto.VersionDetailResponse;
import com.plint.domain.document.dto.VersionEditRequest;
import com.plint.domain.document.dto.VersionEditResponse;
import com.plint.domain.document.dto.VersionFileResponse;
import com.plint.domain.document.service.DocumentAnalyzeService;
import com.plint.domain.document.service.DocumentEditService;
import com.plint.domain.document.service.DocumentQueryService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/versions/{versionId}")
public class DocumentController {

    private final DocumentAnalyzeService documentAnalyzeService;
    private final DocumentEditService documentEditService;
    private final DocumentQueryService documentQueryService;

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_VERSION_NOT_FOUND})
    @Operation(summary = "버전 원문 조회 (DOC-04)",
            description = "프로젝트 팀 멤버. 원문(편집기 JSON) · 섹션 · 추출 확인 항목 · 원본 PDF 10분 링크. 이전 버전은 readOnly. "
                    + "contentRevision = 이 버전 원문이 고쳐진 횟수 (요구사항 직접 추가 REQ-04에 그대로 보냄). "
                    + "추출 확인 항목: PDF 표 · 2단, 붙여넣은 글의 표가 풀린 구간(kind TABLE, originalPage null, "
                    + "originalText = 서버가 '키: 값' · ' | '로 합치기 전 원래 줄들). "
                    + "status EXCLUDED면 분석에서 뺀 구간 (textStart ~ textEnd를 흐리게, 원문 검토 화면에서도)")
    @GetMapping
    public ApiResponse<VersionDetailResponse> get(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable Long versionId) {
        return ApiResponse.success(documentQueryService.version(loginUser.id(), versionId));
    }

    @ApiErrors({ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_VERSION_NOT_FOUND,
            ErrorCode.DOC_409_NOT_ANALYZED})
    @Operation(summary = "원문 검토 조회 (DOC-10)",
            description = "프로젝트 팀 멤버, 분석이 끝난 버전만. 요구사항 밑줄 · 이슈 패널(심각도 높은 순, 같으면 문서 순서) · 진행률")
    @GetMapping("/review")
    public ApiResponse<ReviewResponse> review(@AuthenticationPrincipal LoginUser loginUser,
                                              @PathVariable Long versionId,
                                              @RequestParam(required = false) String field,
                                              @RequestParam(required = false) List<String> detectGroups,
                                              @RequestParam(required = false) String status) {
        return ApiResponse.success(documentQueryService.review(loginUser.id(), versionId, field, detectGroups, status));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_VERSION_NOT_FOUND,
            ErrorCode.AI_409_ALREADY_RUNNING,
            ErrorCode.DOC_409_ALREADY_ANALYZED,
            ErrorCode.DOC_409_NOT_LATEST_VERSION})
    @Operation(summary = "추출 확인 · 원문 수정 (DOC-05)",
            description = "관리자 기획자 · 최신 버전 · 분석 전만. content(편집기 JSON)와 checks 중 하나 이상. "
                    + "checks action: CONFIRM(확인 완료) / EDIT(수정 완료) / REOPEN(다시 고치기) / "
                    + "EXCLUDE(분석에서 빼기: 원문에는 남고 문장 표 · 요구사항 · AI 판정에서 빠짐, 확인 전 개수에서도 빠짐) / "
                    + "INCLUDE(다시 넣기: 확인 전으로)")
    @PatchMapping
    public ApiResponse<VersionEditResponse> edit(@AuthenticationPrincipal LoginUser loginUser,
                                                 @PathVariable Long versionId,
                                                 @RequestBody VersionEditRequest request) {
        return ApiResponse.success(documentEditService.edit(loginUser.id(), versionId, request));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_VERSION_NOT_FOUND,
            ErrorCode.DOC_409_ALREADY_ANALYZED,
            ErrorCode.DOC_409_NOT_LATEST_VERSION,
            ErrorCode.FILE_413_TOO_LARGE,
            ErrorCode.FILE_415_NOT_PDF,
            ErrorCode.DOC_422_PDF_ENCRYPTED,
            ErrorCode.DOC_422_PDF_NO_TEXT})
    @Operation(summary = "추출 확인 중 파일 다시 올리기 (DOC-06)",
            description = "관리자 기획자 · 최신 버전 · 분석 시작 전(EXTRACTED · CHECKING)만. form-data로 file(PDF) 또는 text 중 하나")
    @PutMapping(value = "/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<VersionFileResponse> replaceFile(@AuthenticationPrincipal LoginUser loginUser,
                                                        @PathVariable Long versionId,
                                                        @RequestPart(required = false) MultipartFile file,
                                                        @RequestParam(required = false) String text) {
        return ApiResponse.success(documentEditService.replaceFile(loginUser.id(), versionId, file, text));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_VERSION_NOT_FOUND,
            ErrorCode.AI_409_ALREADY_RUNNING,
            ErrorCode.DOC_409_ALREADY_ANALYZED,
            ErrorCode.DOC_409_EXTRACTION_REMAINING,
            ErrorCode.DOC_409_TABLE_CHECK_PENDING,
            ErrorCode.DOC_409_NOT_LATEST_VERSION})
    @Operation(summary = "AI 분석 시작 (DOC-07)", description = "관리자 기획자만. 202와 jobId를 바로 주고 분석은 비동기로 진행. "
            + "확인 전 추출 항목이 있으면 409 DOC_409_EXTRACTION_REMAINING (force: true면 넘김). "
            + "단 표(TABLE) 항목이 확인 전(PENDING)이면 force여도 409 DOC_409_TABLE_CHECK_PENDING "
            + "(CONFIRM · EDIT · EXCLUDE 중 하나로 처리해야 함)")
    @PostMapping("/analyze")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<AnalyzeResponse> analyze(@AuthenticationPrincipal LoginUser loginUser,
                                                @PathVariable Long versionId,
                                                @RequestBody(required = false) AnalyzeRequest request) {
        boolean force = request != null && Boolean.TRUE.equals(request.force());
        return ApiResponse.success(documentAnalyzeService.start(loginUser.id(), versionId, force));
    }
}
