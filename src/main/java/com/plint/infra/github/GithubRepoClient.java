package com.plint.infra.github;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 프로젝트 GitHub 저장소 확인 · 웹훅 등록 · 삭제 (GitHub REST API, 사용자가 넣은 토큰으로)
 */
@Slf4j
@Component
public class GithubRepoClient {

    private static final String API = "https://api.github.com";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final List<String> EVENTS = List.of("pull_request", "pull_request_review", "check_suite", "push");

    private final RestClient restClient;

    public GithubRepoClient() {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(TIMEOUT);
        requestFactory.setReadTimeout(TIMEOUT);
        this.restClient = RestClient.builder().baseUrl(API).requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    /**
     * @param owner 대소문자는 GitHub에 있는 그대로 (예: GrocerLab)
     */
    public record Repo(String owner, String name) {
    }

    /**
     * 토큰으로 저장소를 읽을 수 있는지 확인. 401 · 403 → 토큰 오류, 404 → 저장소 없음
     */
    public Repo verify(String owner, String name, String token) {
        try {
            RepoResponse repo = restClient.get().uri("/repos/{owner}/{name}", owner, name)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(RepoResponse.class);
            if (repo == null || repo.owner() == null) {
                throw new BusinessException(ErrorCode.GITHUB_404_REPO_NOT_FOUND);
            }
            return new Repo(repo.owner().login(), repo.name());
        } catch (RestClientResponseException e) {
            HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
            if (status == HttpStatus.UNAUTHORIZED || status == HttpStatus.FORBIDDEN) {
                throw new BusinessException(ErrorCode.GITHUB_400_AUTH_FAILED);
            }
            if (status == HttpStatus.NOT_FOUND) {
                throw new BusinessException(ErrorCode.GITHUB_404_REPO_NOT_FOUND);
            }
            log.warn("GitHub 저장소 확인 실패: status={}", e.getStatusCode());
            throw new BusinessException(ErrorCode.GITHUB_503_UNAVAILABLE);
        } catch (RestClientException e) {
            log.warn("GitHub 저장소 확인 실패: {}", e.getMessage());
            throw new BusinessException(ErrorCode.GITHUB_503_UNAVAILABLE);
        }
    }

    /**
     * PR · 리뷰 · 체크 · push 이벤트 웹훅 등록. 실패하면 null (연결은 그대로 하고 웹훅 상태만 FAILED)
     */
    public Long createHook(String owner, String name, String token, String url, String secret) {
        try {
            HookResponse hook = restClient.post().uri("/repos/{owner}/{name}/hooks", owner, name)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("name", "web", "active", true, "events", EVENTS,
                            "config", Map.of("url", url, "content_type", "json", "secret", secret,
                                    "insecure_ssl", "0")))
                    .retrieve()
                    .body(HookResponse.class);
            return hook == null ? null : hook.id();
        } catch (RestClientException e) {
            log.warn("GitHub 웹훅 등록 실패: {}/{} {}", owner, name, e.getMessage());
            return null;
        }
    }

    /**
     * 웹훅 삭제. 이미 없거나 실패해도 연결 해제는 계속함
     */
    public void deleteHook(String owner, String name, String token, Long hookId) {
        try {
            restClient.delete().uri("/repos/{owner}/{name}/hooks/{id}", owner, name, hookId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("GitHub 웹훅 삭제 실패: {}/{} {}", owner, name, e.getMessage());
        }
    }

    private record RepoResponse(String name, Owner owner) {
    }

    private record Owner(String login) {
    }

    private record HookResponse(Long id) {
    }
}
