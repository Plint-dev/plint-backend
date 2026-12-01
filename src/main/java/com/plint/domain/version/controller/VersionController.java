package com.plint.domain.version.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

import com.plint.domain.version.dto.MatchAcceptAiResponse;
import com.plint.domain.version.dto.MatchChoiceRequest;
import com.plint.domain.version.dto.MatchChoiceResponse;
import com.plint.domain.version.dto.MatchCompleteResponse;
import com.plint.domain.version.dto.VersionMatchesResponse;
import com.plint.domain.version.dto.VersionUploadResponse;
import com.plint.domain.version.service.VersionMatchService;
import com.plint.domain.version.service.VersionUploadService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class VersionController {

    private final VersionUploadService versionUploadService;
    private final VersionMatchService versionMatchService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.PROJECT_404_NOT_FOUND,
            ErrorCode.DOC_409_NOT_ANALYZED,
            ErrorCode.DOC_409_VERSION_CHECK_REMAINING,
            ErrorCode.FILE_413_TOO_LARGE,
            ErrorCode.FILE_415_NOT_PDF,
            ErrorCode.DOC_422_PDF_ENCRYPTED,
            ErrorCode.DOC_422_PDF_NO_TEXT})
    @Operation(summary = "새 버전 올리기 (DOC-02)",
            description = "관리자 기획자만. form-data로 file(PDF, 50MB 이하) 또는 text 중 하나. 큰 버전 +1 (v2.1 → v3), "
                    + "기획서가 없는 프로젝트면 v1 (분석 작업 종류 DOC_ANALYZE). "
                    + "최신 버전의 분석 · 새 버전 확인이 끝나야 올릴 수 있음. 이후 추출 확인(DOC-05 · 06) → 분석 시작(DOC-07)에서 "
                    + "앞 버전과 요구사항을 짝지음 (작업 종류 VERSION_MATCH)")
    @PostMapping(value = "/projects/{projectId}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<VersionUploadResponse> upload(@AuthenticationPrincipal LoginUser loginUser,
                                                     @PathVariable Long projectId,
                                                     @RequestPart(required = false) MultipartFile file,
                                                     @RequestParam(required = false) String text) {
        return ApiResponse.success(versionUploadService.upload(loginUser.id(), projectId, file, text));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_VERSION_NOT_FOUND})
    @Operation(summary = "새 버전 확인 항목 조회 (DOC-11)",
            description = "관리자 기획자만. needsReview=true(기본)면 사람이 확인할 짝만. aiChoice는 AI가 미리 고른 답, "
                    + "finalChoice는 고른 답(확인 전 null)")
    @GetMapping("/versions/{versionId}/matches")
    public ApiResponse<VersionMatchesResponse> matches(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long versionId,
                                                       @RequestParam(defaultValue = "true") boolean needsReview) {
        return ApiResponse.success(versionMatchService.matches(loginUser.id(), versionId, needsReview));
    }

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_MATCH_NOT_FOUND,
            ErrorCode.DOC_409_MATCH_LOCKED,
            ErrorCode.DOC_409_NOT_ANALYZED})
    @Operation(summary = "매칭 확인 (DOC-12)",
            description = "관리자 기획자만. finalChoice = SAME_EDITED(같은 문장을 고친 것) / NEW(새로 생긴 문장). "
                    + "확인을 마치기 전에는 다시 고를 수 있음. nextMatchId로 다음 항목")
    @PatchMapping("/version-matches/{matchId}")
    public ApiResponse<MatchChoiceResponse> choose(@AuthenticationPrincipal LoginUser loginUser,
                                                   @PathVariable Long matchId,
                                                   @RequestBody MatchChoiceRequest request) {
        return ApiResponse.success(versionMatchService.choose(loginUser.id(), matchId,
                request == null ? null : request.finalChoice()));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_VERSION_NOT_FOUND,
            ErrorCode.DOC_409_MATCH_LOCKED,
            ErrorCode.DOC_409_NOT_ANALYZED})
    @Operation(summary = "AI 추천 한 번에 적용 (DOC-16)",
            description = "관리자 기획자만. 아직 고르지 않은(finalChoice가 null) 확인 항목 전부를 finalChoice = aiChoice로 정함. "
                    + "이미 고른 항목은 그대로. 확인 마치기는 하지 않으므로 이어서 DOC-13을 부름")
    @PostMapping("/versions/{versionId}/matches/accept-ai")
    public ApiResponse<MatchAcceptAiResponse> acceptAi(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long versionId) {
        return ApiResponse.success(versionMatchService.acceptAi(loginUser.id(), versionId));
    }

    @ApiErrors({ErrorCode.COMMON_403_FORBIDDEN,
            ErrorCode.TEAM_403_NOT_MEMBER,
            ErrorCode.DOC_404_VERSION_NOT_FOUND,
            ErrorCode.DOC_409_MATCH_LOCKED,
            ErrorCode.DOC_409_NOT_ANALYZED,
            ErrorCode.DOC_409_VERSION_CHECK_REMAINING})
    @Operation(summary = "새 버전 확인 완료 (DOC-13)",
            description = "관리자 기획자만. 모든 확인 항목을 고른 뒤. 요구사항 번호를 확정하고 버전을 READY로, 재검사(REVERIFY)를 시작. "
                    + "NEW로 정한 옛 번호의 열린 이슈는 CLOSED + REQ_REPLACED, 새 버전에서 빠진 요구사항의 열린 이슈는 CLOSED + REQ_DELETED. 확인할 항목이 없던 버전은 분석 직후 자동으로 완료됨")
    @PostMapping("/versions/{versionId}/matches/complete")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<MatchCompleteResponse> complete(@AuthenticationPrincipal LoginUser loginUser,
                                                       @PathVariable Long versionId) {
        return ApiResponse.success(versionMatchService.complete(loginUser.id(), versionId));
    }
}
