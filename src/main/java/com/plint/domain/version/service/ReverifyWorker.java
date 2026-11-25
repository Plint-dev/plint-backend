package com.plint.domain.version.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.plint.domain.ai.service.AiJobProgress;
import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.ai.service.AiJobLauncher;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.issue.service.AiIssueCreator;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.requirement.repository.ConflictCandidateRepository;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Judgment;
import com.plint.domain.requirement.service.ConflictJudge;
import com.plint.domain.teamrule.service.TeamRuleService;
import com.plint.domain.version.repository.ReverifyRepository;
import com.plint.domain.version.repository.ReverifyRepository.MaybeResolved;
import com.plint.domain.version.repository.VersionMatchRepository;
import com.plint.domain.version.service.ReverifyLauncher.ReverifyRequested;

/**
 * 재검사 (REVERIFY, #37): 새 버전 확인을 마쳤거나 결정을 원문에 반영한 뒤, 바뀐 문장이 들어간 쌍만 충돌을 다시 판정.
 * - 새 충돌은 AI 이슈로 (같은 두 요구사항의 열린 이슈가 있으면 그 이슈에 이음)
 * - 열린 충돌 이슈의 두 요구사항이 이제 충돌이 아니면 담당자에게 "해결됐을 수 있어요" 알림만 (자동으로 닫지 않음)
 * - 켜진 팀 규칙으로 이 프로젝트를 다시 검사 (RULE_RECHECK 작업)
 * AI 호출 동안은 트랜잭션을 잡지 않음
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReverifyWorker {

    private static final String FAILED = "바뀐 기획서를 다시 검사하는 중 문제가 생겼습니다. 다시 시도해 주세요.";

    private final AiJobRepository aiJobRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final VersionMatchRepository versionMatchRepository;
    private final ReverifyRepository reverifyRepository;
    private final ConflictCandidateRepository conflictCandidateRepository;
    private final ConflictJudge conflictJudge;
    private final AiIssueCreator aiIssueCreator;
    private final AiJobProgress aiJobProgress;
    private final NotificationRepository notificationRepository;
    private final TeamRuleService teamRuleService;
    private final AiJobLauncher aiJobLauncher;
    private final TransactionTemplate transactionTemplate;

    @TransactionalEventListener
    public void onRequested(ReverifyRequested event) {
        aiJobLauncher.launch(event.jobId(), () -> run(event.jobId()));
    }

    public void run(Long jobId) {
        try {
            Target target = transactionTemplate.execute(status -> {
                AiJob job = job(jobId);
                job.start();
                DocumentVersion version = documentVersionRepository.findById(job.getTargetId()).orElseThrow();
                List<Long> changed = versionMatchRepository
                        .previousReady(version.getProjectId(), version.getMajor(), version.getMinor())
                        .map(previousId -> reverifyRepository.changedRevisions(version.getId(), previousId))
                        .orElse(List.of());
                int candidates = conflictCandidateRepository.replaceForChanged(version.getId(), changed);
                return new Target(version.getProjectId(), version.getId(), changed.size(), candidates);
            });

            // 진행률: 바뀐 문장 후보 10 → 충돌 판정 ~90 → 이슈 · 규칙 재검사 끝 100
            aiJobProgress.update(jobId, 10);
            List<Judgment> judgments = target.candidates() == 0 ? List.of()
                    : conflictJudge.judge(conflictCandidateRepository.findPairs(target.versionId()),
                            aiJobProgress.range(jobId, 10, 90));

            transactionTemplate.executeWithoutResult(status -> {
                conflictCandidateRepository.saveJudgments(judgments);
                conflictCandidateRepository.linkExistingIssues(target.versionId());
                int issues = aiIssueCreator.createFromConflicts(target.projectId(), target.versionId());
                List<MaybeResolved> resolved = reverifyRepository.maybeResolved(target.versionId());
                resolved.forEach(issue -> notificationRepository.save(issue.assigneeId(), issue.teamId(),
                        "ISSUE_MAYBE_RESOLVED", Map.of("issueId", issue.issueId(),
                                "label", "I-%02d".formatted(issue.issueNo()), "title", issue.title(),
                                "projectId", issue.projectId())));
                int rules = target.changed() == 0 ? 0 : teamRuleService.recheckProject(target.projectId(),
                        reverifyRepository.teamOf(target.projectId()));
                job(jobId).finish(LocalDateTime.now());
                log.info("재검사: versionId={} changed={} candidates={} issues={} maybeResolved={} ruleRechecks={}",
                        target.versionId(), target.changed(), target.candidates(), issues, resolved.size(), rules);
            });
        } catch (RuntimeException e) {
            log.error("재검사 실패: jobId={}", jobId, e);
            transactionTemplate.executeWithoutResult(status -> job(jobId).fail(FAILED, LocalDateTime.now()));
        }
    }

    private record Target(Long projectId, Long versionId, int changed, int candidates) {
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }
}
