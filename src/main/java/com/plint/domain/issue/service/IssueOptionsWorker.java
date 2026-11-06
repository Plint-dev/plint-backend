package com.plint.domain.issue.service;

import java.time.LocalDateTime;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.ai.service.AiJobLauncher;
import com.plint.domain.issue.repository.IssueOptionRepository;
import com.plint.domain.issue.repository.IssueQueryRepository;
import com.plint.domain.issue.repository.IssueQueryRepository.Detail;
import com.plint.domain.issue.service.IssueOptionGenerator.Generated;
import com.plint.domain.issue.service.IssueOptionService.IssueOptionsRequested;
import com.plint.domain.issue.service.IssueOptionsPrompt.Input;

/**
 * 참고 선택지 작업 실행 (② 이슈를 처음 열 때). AI 호출 동안은 트랜잭션을 잡지 않음
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IssueOptionsWorker {

    private static final String FAILED = "참고 선택지를 만드는 중 문제가 생겼습니다. 다시 시도해 주세요.";

    private final AiJobRepository aiJobRepository;
    private final IssueQueryRepository issueQueryRepository;
    private final IssueOptionRepository issueOptionRepository;
    private final IssueOptionGenerator issueOptionGenerator;
    private final TransactionTemplate transactionTemplate;
    private final AiJobLauncher aiJobLauncher;

    // 작업 커밋 뒤 AI 실행기로 (대기열이 꽉 차면 작업을 바로 실패로)
    @TransactionalEventListener
    public void onRequested(IssueOptionsRequested event) {
        aiJobLauncher.launch(event.jobId(), () -> run(event.jobId()));
    }

    public void run(Long jobId) {
        try {
            Input input = transactionTemplate.execute(status -> {
                AiJob job = job(jobId);
                job.start();
                return input(job.getTargetId());
            });
            Generated generated = issueOptionGenerator.generate(input);
            transactionTemplate.executeWithoutResult(status -> {
                AiJob job = job(jobId);
                issueOptionRepository.replace(job.getTargetId(), generated);
                job.finish(LocalDateTime.now());
            });
            log.info("참고 선택지: jobId={} options={} perspectives={}", jobId, generated.options().size(),
                    generated.perspectives().size());
        } catch (RuntimeException e) {
            log.error("참고 선택지 실패: jobId={}", jobId, e);
            transactionTemplate.executeWithoutResult(status -> job(jobId).fail(FAILED, LocalDateTime.now()));
        }
    }

    private Input input(Long issueId) {
        Detail issue = issueQueryRepository.detail(issueId).orElseThrow();
        List<String> requirements = issueQueryRepository.requirements(issueId).stream()
                .map(requirement -> "R-%02d %s".formatted(requirement.reqNo(), requirement.text()))
                .toList();
        return new Input("I-%02d".formatted(issue.issueNo()), issue.title(), issue.issueType(), issue.detectType(),
                issue.summary(), issue.description(), requirements, issue.quoteText(), issue.quoteProposedText(),
                issueOptionRepository.pastDecisions(issueId));
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }
}
