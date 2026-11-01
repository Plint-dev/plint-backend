package com.plint.domain.document.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.document.dto.AnalyzeRequest;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.document.service.DocumentAnalyzeService;
import com.plint.global.response.ApiResponse;
import com.plint.global.security.LoginUser;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/versions/{versionId}")
public class DocumentController {

    private final DocumentAnalyzeService documentAnalyzeService;

    @Operation(summary = "AI 분석 시작 (DOC-07)", description = "관리자 기획자만. 202와 jobId를 바로 주고 분석은 비동기로 진행")
    @PostMapping("/analyze")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<AnalyzeResponse> analyze(@AuthenticationPrincipal LoginUser loginUser,
                                                @PathVariable Long versionId,
                                                @RequestBody(required = false) AnalyzeRequest request) {
        boolean force = request != null && Boolean.TRUE.equals(request.force());
        return ApiResponse.success(documentAnalyzeService.start(loginUser.id(), versionId, force));
    }
}
