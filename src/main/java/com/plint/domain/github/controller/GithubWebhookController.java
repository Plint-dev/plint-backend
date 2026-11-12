package com.plint.domain.github.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.plint.domain.github.service.GithubWebhookService;
import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;
import com.plint.global.response.ApiResponse;

@RestController
@RequiredArgsConstructor
public class GithubWebhookController {

    private final GithubWebhookService githubWebhookService;

    @ApiErrors({ErrorCode.COMMON_400_VALIDATION,
            ErrorCode.GITHUB_401_INVALID_SIGNATURE,
            ErrorCode.GITHUB_404_REPO_NOT_FOUND})
    @Operation(summary = "GitHub 웹훅 수신 (TSK-18)",
            description = "GitHub이 부름 (토큰 없이, 프론트엔드는 안 부름). 저장소 웹훅 시크릿으로 X-Hub-Signature-256 확인 뒤 "
                    + "pull_request · pull_request_review · check_suite · push 반영. 브랜치 · PR 제목 · 커밋의 T-번호로 "
                    + "태스크에 자동 연결(AUTO)")
    @PostMapping("/api/v1/webhooks/github")
    public ApiResponse<Void> receive(@RequestHeader(value = "X-GitHub-Event", required = false) String event,
                                     @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
                                     @RequestBody byte[] body) {
        githubWebhookService.receive(event, signature, body);
        return ApiResponse.success();
    }
}
