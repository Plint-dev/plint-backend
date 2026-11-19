package com.plint.domain.github.service;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.github.repository.GithubRepoRepository;
import com.plint.domain.github.repository.GithubRepoRepository.Row;
import com.plint.domain.github.repository.PullRequestRepository;
import com.plint.domain.github.repository.PullRequestRepository.Incoming;
import com.plint.domain.github.service.TaskLabels.Label;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.github.TokenCipher;

/**
 * GitHub 웹훅 (TSK-18). 저장소 웹훅 시크릿으로 X-Hub-Signature-256 서명을 확인한 뒤
 * PR 상태 · 리뷰 · 체크를 반영하고, 브랜치 · PR 제목 · 커밋 메시지의 T-번호로 태스크에 자동 연결(AUTO).
 * 같은 이벤트가 다시 와도 결과가 같도록 덮어쓰기 · 이미 있으면 넘어가기로만 씀
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GithubWebhookService {

    private static final String SIGNATURE_PREFIX = "sha256=";

    private final GithubRepoRepository githubRepoRepository;
    private final PullRequestRepository pullRequestRepository;
    private final TokenCipher tokenCipher;
    private final ObjectMapper objectMapper;

    @Transactional
    public void receive(String event, String signature, byte[] body) {
        JsonNode payload;
        try {
            payload = objectMapper.readTree(body);
        } catch (JacksonException e) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "웹훅 본문을 읽을 수 없습니다.");
        }
        JsonNode repository = payload.path("repository");
        String owner = repository.path("owner").path("login").asString("");
        String name = repository.path("name").asString("");
        Row repo = githubRepoRepository.connectedByName(owner, name)
                .filter(row -> row.secretEnc() != null)
                .orElseThrow(() -> new BusinessException(ErrorCode.GITHUB_404_REPO_NOT_FOUND));
        if (!valid(signature, body, tokenCipher.decrypt(repo.secretEnc()))) {
            throw new BusinessException(ErrorCode.GITHUB_401_INVALID_SIGNATURE);
        }
        // 숨기거나 삭제한 프로젝트는 반영하지 않음 (GitHub이 다시 보내지 않게 성공으로 응답)
        if (!githubRepoRepository.isProjectActive(repo.projectId())) {
            log.debug("숨기거나 삭제한 프로젝트의 GitHub 이벤트 무시: projectId={}", repo.projectId());
            return;
        }
        switch (event == null ? "" : event) {
            case "pull_request" -> pullRequest(repo, payload.path("pull_request"));
            case "pull_request_review" -> review(repo, payload);
            case "check_suite" -> checkSuite(repo, payload.path("check_suite"));
            case "push" -> push(repo, payload);
            default -> log.debug("처리하지 않는 GitHub 이벤트: {}", event);
        }
    }

    // PR을 저장하고 브랜치 · 제목의 T-번호로 자동 연결
    private Long pullRequest(Row repo, JsonNode pr) {
        if (pr.isMissingNode() || !pr.path("number").isNumber()) {
            return null;
        }
        boolean merged = pr.path("merged").asBoolean(false) || pr.hasNonNull("merged_at");
        String state = merged ? "MERGED" : "closed".equals(pr.path("state").asString("")) ? "CLOSED" : "OPEN";
        String title = cut(pr.path("title").asString(""), 300);
        String branch = blankToNull(cut(pr.path("head").path("ref").asString(""), 255));
        Long prId = pullRequestRepository.upsert(repo.repoId(), new Incoming(pr.path("number").asInt(), title, branch,
                blankToNull(cut(pr.path("user").path("login").asString(""), 100)), state,
                cut(pr.path("html_url").asString(""), 500),
                pr.hasNonNull("merged_at") ? OffsetDateTime.parse(pr.path("merged_at").asString()) : null));
        link(repo, List.of(prId), TaskLabels.find(branch, title));
        return prId;
    }

    // 리뷰 제출: 승인 · 수정 요청만 반영 (댓글만 단 리뷰는 그대로)
    private void review(Row repo, JsonNode payload) {
        Long prId = pullRequest(repo, payload.path("pull_request"));
        String state = payload.path("review").path("state").asString("").toLowerCase();
        if (prId == null || !"submitted".equals(payload.path("action").asString(""))) {
            return;
        }
        switch (state) {
            case "approved" -> pullRequestRepository.updateReview(prId, "APPROVED");
            case "changes_requested" -> pullRequestRepository.updateReview(prId, "CHANGES_REQUESTED");
            default -> {
            }
        }
    }

    // 체크 묶음: 끝나면 성공 / 실패, 그 전엔 진행 중
    private void checkSuite(Row repo, JsonNode suite) {
        List<Integer> numbers = new ArrayList<>();
        suite.path("pull_requests").forEach(pr -> numbers.add(pr.path("number").asInt()));
        String checks;
        if (!"completed".equals(suite.path("status").asString(""))) {
            checks = "PENDING";
        } else {
            String conclusion = suite.path("conclusion").asString("");
            checks = "success".equals(conclusion) || "neutral".equals(conclusion) || "skipped".equals(conclusion)
                    ? "SUCCESS" : "FAILURE";
        }
        pullRequestRepository.updateChecks(repo.repoId(), numbers, checks);
    }

    // push: 그 브랜치의 PR을 커밋 메시지의 T-번호로 연결
    private void push(Row repo, JsonNode payload) {
        String ref = payload.path("ref").asString("");
        if (!ref.startsWith("refs/heads/")) {
            return;
        }
        List<Long> prIds = pullRequestRepository.idsByBranch(repo.repoId(), ref.substring("refs/heads/".length()));
        List<String> messages = new ArrayList<>();
        payload.path("commits").forEach(commit -> messages.add(commit.path("message").asString("")));
        link(repo, prIds, TaskLabels.find(messages.toArray(String[]::new)));
    }

    private void link(Row repo, List<Long> prIds, Set<Label> labels) {
        for (Label label : labels) {
            for (Long taskId : pullRequestRepository.taskIds(repo.projectId(), label.taskNo(), label.subNo())) {
                prIds.forEach(prId -> pullRequestRepository.linkAuto(taskId, prId));
            }
        }
    }

    // HMAC-SHA256(본문, 시크릿)을 시간 차이 없이 비교
    static boolean valid(String signature, byte[] body, String secret) {
        if (signature == null || !signature.startsWith(SIGNATURE_PREFIX)) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = mac.doFinal(body);
            byte[] actual = HexFormat.of().parseHex(signature.substring(SIGNATURE_PREFIX.length()));
            return MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException e) {
            return false;
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("웹훅 서명 확인 실패", e);
        }
    }

    private static String cut(String value, int limit) {
        return value.length() > limit ? value.substring(0, limit) : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
