package com.plint.domain.teamrule.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.ai.service.AiJobLauncher;
import com.plint.domain.issue.entity.IssueType;
import com.plint.domain.issue.repository.IssueWriteRepository;
import com.plint.domain.issue.repository.IssueWriteRepository.NewIssue;
import com.plint.domain.issue.service.AssigneeRule;
import com.plint.domain.issue.service.AssigneeRule.Member;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.requirement.repository.RequirementWriteRepository;
import com.plint.domain.teamrule.repository.RuleCheckRepository;
import com.plint.domain.teamrule.repository.RuleCheckRepository.Candidate;
import com.plint.domain.teamrule.repository.TeamRuleRepository;
import com.plint.domain.teamrule.repository.TeamRuleRepository.Rule;
import com.plint.domain.teamrule.service.RuleJudge.Violation;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 규칙 재검사 작업 (RULE_RECHECK, 프로젝트 하나 · 규칙 하나): 규칙 문장 임베딩 → 최신 버전 요구사항 중 가까운 10개(유사도 0.3 이상)
 * → LLM 판정 → 확신 0.7 이상 위반은 TEAM_RULE(법 · 규제 규칙은 LEGAL) 이슈로 (같은 규칙 · 요구사항으로 열린 이슈가 있으면 만들지 않음).
 * 끝나면 대표 관리자에게 RULE_RECHECK_DONE 알림. AI 호출 동안은 트랜잭션을 잡지 않음
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RuleRecheckWorker {

    static final int CANDIDATES = 10;
    static final double MIN_SIMILARITY = 0.3;
    private static final String FAILED = "규칙으로 기획서를 다시 검사하는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final int SUMMARY_LIMIT = 300;

    private final AiJobRepository aiJobRepository;
    private final TeamRuleRepository teamRuleRepository;
    private final RuleCheckRepository ruleCheckRepository;
    private final IssueWriteRepository issueWriteRepository;
    private final NotificationRepository notificationRepository;
    private final OpenAiEmbeddingClient embeddingClient;
    private final RuleJudge ruleJudge;
    private final AiJobLauncher aiJobLauncher;
    private final TransactionTemplate transactionTemplate;

    /**
     * 작업 커밋 뒤 실행하라는 신호
     */
    public record RuleRecheckRequested(Long jobId) {
    }

    @TransactionalEventListener
    public void onRequested(RuleRecheckRequested event) {
        aiJobLauncher.launch(event.jobId(), () -> run(event.jobId()));
    }

    public void run(Long jobId) {
        try {
            Target target = transactionTemplate.execute(status -> {
                AiJob job = job(jobId);
                job.start();
                return new Target(job.getProjectId(), teamRuleRepository.findActive(job.getTargetId()),
                        ruleCheckRepository.latestReadyVersion(job.getProjectId()));
            });
            // 그사이 규칙을 끄거나 지웠거나, 분석이 끝난 기획서가 없으면 할 일 없음
            if (target.rule().isEmpty() || target.versionId().isEmpty()) {
                transactionTemplate.executeWithoutResult(status -> job(jobId).finish(LocalDateTime.now()));
                return;
            }
            Rule rule = target.rule().get();
            Long versionId = target.versionId().get();

            float[] vector = embeddingClient.embed(List.of(rule.content())).getFirst();
            List<Candidate> candidates = ruleCheckRepository.nearest(versionId,
                    RequirementWriteRepository.vectorLiteral(vector), CANDIDATES, MIN_SIMILARITY);
            List<Violation> violations = ruleJudge.judge(rule.content(), rule.category(), candidates);

            transactionTemplate.executeWithoutResult(status -> {
                // AI를 기다리는 사이 규칙을 끄거나 지우거나 고쳤거나 이 프로젝트를 적용 프로젝트에서 뺐으면 이슈를 만들지 않음 (수정 · 삭제와 같은 행 잠금)
                boolean unchanged = teamRuleRepository.findForUpdate(rule.ruleId())
                        .filter(current -> current.active() && current.content().equals(rule.content())
                                && current.category().equals(rule.category()))
                        .isPresent()
                        && teamRuleRepository.appliesTo(rule.ruleId(), target.projectId());
                int created = unchanged ? createIssues(target.projectId(), versionId, rule, violations) : 0;
                AiJob job = job(jobId);
                job.finish(LocalDateTime.now());
                notifyOwner(rule, target.projectId(), created);
                log.info("규칙 재검사: ruleId={} projectId={} candidates={} issues={}", rule.ruleId(),
                        target.projectId(), candidates.size(), created);
            });
        } catch (RuntimeException e) {
            log.error("규칙 재검사 실패: jobId={}", jobId, e);
            transactionTemplate.executeWithoutResult(status -> job(jobId).fail(FAILED, LocalDateTime.now()));
        }
    }

    private record Target(Long projectId, Optional<Rule> rule, Optional<Long> versionId) {
    }

    private int createIssues(Long projectId, Long versionId, Rule rule, List<Violation> violations) {
        if (violations.isEmpty()) {
            return 0;
        }
        // 같은 규칙의 재검사가 겹쳐도 같은 위반을 두 번 만들지 않게 잠근 뒤 확인
        issueWriteRepository.lockProject(projectId);
        List<Violation> fresh = violations.stream()
                .filter(violation -> !ruleCheckRepository.hasOpenViolation(rule.ruleId(),
                        violation.requirement().requirementId()))
                .toList();
        List<Member> members = new ArrayList<>(issueWriteRepository.members(projectId));
        for (Violation violation : fresh) {
            IssueType type = IssueType.fromFields(violation.requirement().fields());
            Long assigneeId = AssigneeRule.choose(type, true, members);
            Long issueId = issueWriteRepository.insert(NewIssue.ai(projectId, violation.title(), violation.reason(),
                    summary(violation.reason()), type, detectType(rule), violation.severity(), assigneeId, versionId,
                    List.of(violation.requirement().requirementId())));
            ruleCheckRepository.linkRule(issueId, rule.ruleId());
            AssigneeRule.countAssigned(members, assigneeId);
        }
        return fresh.size();
    }

    // 법 · 규제 규칙 위반은 LEGAL, 팀 규칙 위반은 TEAM_RULE
    private static String detectType(Rule rule) {
        return "LEGAL".equals(rule.category()) ? "LEGAL" : "TEAM_RULE";
    }

    private void notifyOwner(Rule rule, Long projectId, int created) {
        issueWriteRepository.members(projectId).stream()
                .filter(Member::owner)
                .findFirst()
                .ifPresent(owner -> notificationRepository.save(owner.userId(), rule.teamId(), "RULE_RECHECK_DONE",
                        Map.of("ruleId", rule.ruleId(), "projectId", projectId, "content", rule.content(),
                                "newIssues", created)));
    }

    private static String summary(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.length() > SUMMARY_LIMIT ? reason.substring(0, SUMMARY_LIMIT - 1) + "…" : reason;
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }
}
