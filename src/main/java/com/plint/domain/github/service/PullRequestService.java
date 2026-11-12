package com.plint.domain.github.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.github.dto.PullRequestLinkRequest;
import com.plint.domain.github.dto.PullRequestLinkResponse;
import com.plint.domain.github.dto.PullRequestResponse;
import com.plint.domain.github.repository.GithubRepoRepository;
import com.plint.domain.github.repository.PullRequestRepository;
import com.plint.domain.github.repository.PullRequestRepository.Listed;
import com.plint.domain.github.repository.PullRequestRepository.Owned;
import com.plint.domain.requirement.repository.RequirementWriteRepository;
import com.plint.domain.task.repository.TaskRepository;
import com.plint.domain.task.repository.TaskRepository.Row;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * PR 목록 (TSK-15) · 태스크에 직접 연결 (TSK-16) · 연결 끊기 (TSK-17). 개발 직무(FRONTEND · BACKEND)만
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PullRequestService {

    static final double SUGGEST_MIN_SIMILARITY = 0.4;
    private static final Set<String> STATES = Set.of("OPEN", "MERGED", "CLOSED");

    private final GithubRepoRepository githubRepoRepository;
    private final PullRequestRepository pullRequestRepository;
    private final TaskRepository taskRepository;
    private final TeamPermission teamPermission;
    private final OpenAiEmbeddingClient embeddingClient;

    /**
     * 연결된 저장소의 PR. 연결 안 된 PR에는 PR 제목 · 브랜치와 가장 가까운 요구사항의 열린 태스크를 추천
     * (임베딩 호출이 실패하면 추천만 빠짐)
     */
    @Transactional(readOnly = true)
    public List<PullRequestResponse> list(Long userId, Long projectId, boolean unlinked, String state) {
        requireDeveloper(userId, projectId);
        if (state != null && !STATES.contains(state)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "state는 OPEN / MERGED / CLOSED 중에서 보내 주세요.");
        }
        Long repoId = githubRepoRepository.connected(projectId)
                .orElseThrow(() -> new BusinessException(ErrorCode.GITHUB_404_NOT_CONNECTED)).repoId();
        List<Listed> pullRequests = pullRequestRepository.list(repoId, unlinked, state);
        Map<Long, PullRequestResponse.SuggestedTask> suggested = suggest(projectId,
                pullRequests.stream().filter(pr -> !pr.linked()).toList());
        return pullRequests.stream()
                .map(pr -> new PullRequestResponse(pr.prId(), pr.number(), pr.title(), pr.branch(), pr.author(),
                        pr.state(), pr.review(), pr.checks(), pr.url(), pr.linked(), suggested.get(pr.prId())))
                .toList();
    }

    @Transactional
    public PullRequestLinkResponse link(Long userId, Long taskId, PullRequestLinkRequest request) {
        Row task = task(userId, taskId);
        if (request == null || request.prId() == null) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "prId를 보내 주세요.");
        }
        Owned pr = pullRequestRepository.find(request.prId())
                .filter(found -> found.projectId().equals(task.projectId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.GITHUB_404_PR_NOT_FOUND));
        if (!pullRequestRepository.linkManual(taskId, pr.prId())) {
            throw new BusinessException(ErrorCode.TASK_409_PR_ALREADY_LINKED);
        }
        return new PullRequestLinkResponse(taskId, pr.prId(), "MANUAL");
    }

    /**
     * 자동 · 직접 연결 모두 끊을 수 있음 (같은 PR이 다시 이벤트로 오면 T-번호로 다시 자동 연결될 수 있음)
     */
    @Transactional
    public void unlink(Long userId, Long taskId, Long prId) {
        task(userId, taskId);
        if (!pullRequestRepository.unlink(taskId, prId)) {
            throw new BusinessException(ErrorCode.TASK_404_PR_LINK_NOT_FOUND);
        }
    }

    private Map<Long, PullRequestResponse.SuggestedTask> suggest(Long projectId, List<Listed> unlinked) {
        Map<Long, PullRequestResponse.SuggestedTask> suggested = new HashMap<>();
        if (unlinked.isEmpty()) {
            return suggested;
        }
        List<String> texts = new ArrayList<>();
        unlinked.forEach(pr -> texts.add(pr.title() + (pr.branch() == null ? "" : " (" + pr.branch() + ")")));
        List<float[]> vectors;
        try {
            vectors = embeddingClient.embed(texts);
        } catch (RuntimeException e) {
            log.warn("PR 추천 태스크 임베딩 실패, 추천 없이 보여 줌: {}", e.getMessage());
            return suggested;
        }
        for (int i = 0; i < unlinked.size(); i++) {
            Long prId = unlinked.get(i).prId();
            pullRequestRepository.suggest(projectId, RequirementWriteRepository.vectorLiteral(vectors.get(i)),
                            SUGGEST_MIN_SIMILARITY)
                    .ifPresent(task -> suggested.put(prId, new PullRequestResponse.SuggestedTask(task.taskId(),
                            TaskRepository.label(task.taskNo(), task.subNo()), task.title())));
        }
        return suggested;
    }

    private Row task(Long userId, Long taskId) {
        Row task = taskRepository.find(taskId).orElseThrow(() -> new BusinessException(ErrorCode.TASK_404_NOT_FOUND));
        teamPermission.requireAnyJob(userId, task.teamId(), Job.FRONTEND, Job.BACKEND);
        return task;
    }

    private TeamMembership requireDeveloper(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        return teamPermission.requireAnyJob(userId, membership.teamId(), Job.FRONTEND, Job.BACKEND);
    }
}
