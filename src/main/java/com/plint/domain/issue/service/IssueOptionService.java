package com.plint.domain.issue.service;

import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.issue.dto.IssueOptionsResponse;
import com.plint.domain.issue.repository.IssueOptionRepository;
import com.plint.domain.issue.repository.IssueOptionRepository.Job;
import com.plint.domain.issue.repository.IssueQueryRepository;
import com.plint.domain.issue.repository.IssueQueryRepository.Detail;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * AI 참고 선택지 조회 (ISS-05). ② 이슈를 처음 열 때 만들기 시작하고, 만든 것은 저장해 다음부터 바로 돌려줌.
 * 여러 명이 동시에 처음 열어도 이슈 행을 잠가 작업은 하나만. 결정된 이슈는 만들지 않음
 */
@Service
@RequiredArgsConstructor
public class IssueOptionService {

    private static final Set<String> OPEN = Set.of("DISCUSSION", "REQUESTING", "HELD");
    private static final Set<String> RUNNING = Set.of("QUEUED", "RUNNING");

    private final IssueQueryRepository issueQueryRepository;
    private final IssueOptionRepository issueOptionRepository;
    private final AiJobRepository aiJobRepository;
    private final TeamPermission teamPermission;
    private final ApplicationEventPublisher eventPublisher;
    private final JdbcClient jdbcClient;

    /**
     * 팀 멤버 누구나. GENERATING이면 프론트엔드는 jobId로 상태를 보다가 끝나면 다시 부름
     */
    @Transactional
    public IssueOptionsResponse options(Long userId, Long issueId) {
        Detail issue = issue(issueId);
        teamPermission.requireMember(userId, issue.teamId());
        if (issueOptionRepository.exists(issueId)) {
            return ready(issueId);
        }

        lock(issueId);
        if (issueOptionRepository.exists(issueId)) {
            return ready(issueId);
        }
        Job job = issueOptionRepository.latestJob(issueId).orElse(null);
        if (job != null && RUNNING.contains(job.status())) {
            return IssueOptionsResponse.pending("GENERATING", job.jobId());
        }
        // 결정된 이슈는 새로 만들지 않고, 다시 시도도 막혀 있어 실패를 보여주지 않음
        boolean open = OPEN.contains(issue(issueId).status());
        if (open && job != null && "FAILED".equals(job.status())) {
            return IssueOptionsResponse.pending("FAILED", job.jobId());
        }
        if (job != null || !open) {
            return ready(issueId);
        }
        return IssueOptionsResponse.pending("GENERATING", start(issue).getId());
    }

    /**
     * 실패한 선택지 작업 다시 시도 (DOC-09). 팀 멤버 누구나, 결정 전 이슈만
     */
    @Transactional
    public AnalyzeResponse retry(Long userId, Long issueId) {
        Detail issue = issue(issueId);
        teamPermission.requireMember(userId, issue.teamId());
        lock(issueId);
        if (!OPEN.contains(issue(issueId).status())) {
            throw new BusinessException(ErrorCode.ISSUE_409_ALREADY_DECIDED);
        }
        Job job = issueOptionRepository.latestJob(issueId).orElse(null);
        if (job != null && RUNNING.contains(job.status())) {
            throw new BusinessException(ErrorCode.AI_409_ALREADY_RUNNING, "참고 선택지를 이미 만들고 있습니다.");
        }
        if (issueOptionRepository.exists(issueId)) {
            throw new BusinessException(ErrorCode.AI_409_NOT_FAILED, "참고 선택지가 이미 있습니다.");
        }
        AiJob started = start(issue);
        return new AnalyzeResponse(started.getId(), started.getKind(), started.getStatus());
    }

    private AiJob start(Detail issue) {
        AiJob job = aiJobRepository.save(AiJob.queue(issue.projectId(), AiJobKind.ISSUE_OPTIONS, issue.issueId()));
        eventPublisher.publishEvent(new IssueOptionsRequested(job.getId()));
        return job;
    }

    private IssueOptionsResponse ready(Long issueId) {
        return IssueOptionsResponse.ready(issueOptionRepository.perspectives(issueId), issueOptionRepository.items(issueId));
    }

    private Detail issue(Long issueId) {
        return issueQueryRepository.detail(issueId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ISSUE_404_NOT_FOUND));
    }

    private void lock(Long issueId) {
        jdbcClient.sql("SELECT issue_id FROM issues WHERE issue_id = :id FOR UPDATE")
                .param("id", issueId)
                .query(Long.class)
                .single();
    }

    /**
     * 작업 커밋 뒤 비동기로 선택지를 만들라는 신호
     */
    public record IssueOptionsRequested(Long jobId) {
    }
}
