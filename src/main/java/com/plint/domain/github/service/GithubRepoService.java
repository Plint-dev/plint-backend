package com.plint.domain.github.service;

import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.github.dto.GithubConnectRequest;
import com.plint.domain.github.dto.GithubStatusResponse;
import com.plint.domain.github.repository.GithubRepoRepository;
import com.plint.domain.github.repository.GithubRepoRepository.Row;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;
import com.plint.infra.github.GithubRepoClient;
import com.plint.infra.github.GithubRepoClient.Repo;
import com.plint.infra.github.GithubRepoProperties;
import com.plint.infra.github.TokenCipher;

/**
 * 프로젝트 GitHub 저장소 연결 상태 (TSK-12) · 연결 (TSK-13) · 해제 (TSK-14). 개발 직무(FRONTEND · BACKEND)만.
 * 토큰으로 저장소를 확인하고 웹훅을 등록하며, 토큰 · 웹훅 시크릿은 암호화해 저장
 */
@Service
@RequiredArgsConstructor
public class GithubRepoService {

    // GitHub 소유자 · 저장소 이름에 쓸 수 있는 글자
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private final GithubRepoRepository githubRepoRepository;
    private final GithubRepoClient githubRepoClient;
    private final GithubRepoProperties properties;
    private final TokenCipher tokenCipher;
    private final TeamPermission teamPermission;
    private final JdbcClient jdbcClient;

    @Transactional(readOnly = true)
    public GithubStatusResponse status(Long userId, Long projectId) {
        requireDeveloper(userId, projectId);
        return githubRepoRepository.connected(projectId).map(GithubRepoService::response)
                .orElse(GithubStatusResponse.disconnected());
    }

    /**
     * 이미 연결돼 있으면 새 저장소로 바꿈 (앞 저장소 웹훅은 지움). 예전에 연결했던 같은 저장소면 그 행을 다시 씀
     */
    @Transactional
    public GithubStatusResponse connect(Long userId, Long projectId, GithubConnectRequest request) {
        requireDeveloper(userId, projectId);
        if (request == null || blank(request.owner()) || blank(request.name()) || blank(request.accessToken())) {
            throw invalid("owner · name · accessToken을 보내 주세요.");
        }
        String owner = request.owner().strip();
        String name = request.name().strip();
        String token = request.accessToken().strip();
        if (!NAME.matcher(owner).matches() || !NAME.matcher(name).matches()) {
            throw invalid("저장소 소유자 · 이름을 확인해 주세요.");
        }
        if (!tokenCipher.configured()) {
            throw new BusinessException(ErrorCode.GITHUB_503_NOT_CONFIGURED);
        }
        Repo repo = githubRepoClient.verify(owner, name, token);

        jdbcClient.sql("SELECT project_id FROM projects WHERE project_id = :id FOR UPDATE")
                .param("id", projectId).query(Long.class).single();
        githubRepoRepository.connected(projectId).ifPresent(this::disconnect);

        String secret = tokenCipher.newSecret();
        String tokenEnc = tokenCipher.encrypt(token);
        String secretEnc = tokenCipher.encrypt(secret);
        Long repoId = githubRepoRepository.same(projectId, repo.owner(), repo.name())
                .map(existing -> {
                    githubRepoRepository.reconnect(existing.repoId(), repo.owner(), repo.name(), tokenEnc, secretEnc);
                    return existing.repoId();
                })
                .orElseGet(() -> githubRepoRepository.insert(projectId, repo.owner(), repo.name(), tokenEnc,
                        secretEnc));
        Long hookId = properties.webhookConfigured()
                ? githubRepoClient.createHook(repo.owner(), repo.name(), token, properties.webhookUrl(), secret)
                : null;
        githubRepoRepository.updateWebhook(repoId, hookId);
        return response(githubRepoRepository.connected(projectId).orElseThrow());
    }

    /**
     * 웹훅을 지우고 토큰 · 시크릿을 지움. 받은 PR 기록과 태스크 연결은 남음
     */
    @Transactional
    public void disconnect(Long userId, Long projectId) {
        requireDeveloper(userId, projectId);
        Row repo = githubRepoRepository.connected(projectId)
                .orElseThrow(() -> new BusinessException(ErrorCode.GITHUB_404_NOT_CONNECTED));
        disconnect(repo);
    }

    private void disconnect(Row repo) {
        if (repo.webhookId() != null && repo.tokenEnc() != null && tokenCipher.configured()) {
            githubRepoClient.deleteHook(repo.owner(), repo.name(), tokenCipher.decrypt(repo.tokenEnc()),
                    repo.webhookId());
        }
        githubRepoRepository.disconnect(repo.repoId());
    }

    private TeamMembership requireDeveloper(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        return teamPermission.requireAnyJob(userId, membership.teamId(), Job.FRONTEND, Job.BACKEND);
    }

    private static GithubStatusResponse response(Row repo) {
        return new GithubStatusResponse(true, repo.owner(), repo.name(),
                repo.connectedAt().atZoneSameInstant(KstTime.ZONE).toOffsetDateTime(), repo.webhookStatus());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
