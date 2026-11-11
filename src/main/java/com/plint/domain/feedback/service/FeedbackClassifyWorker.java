package com.plint.domain.feedback.service;

import java.time.LocalDateTime;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.ai.service.AiJobLauncher;
import com.plint.domain.feedback.repository.FeedbackRepository;
import com.plint.domain.feedback.repository.FeedbackRepository.Unclassified;
import com.plint.domain.feedback.service.FeedbackClassifier.Result;

/**
 * 피드백 AI 분류 (FEEDBACK_CLASSIFY, 프로젝트 하나). 1시간마다 + 스토어 수집 직후.
 * 미분류 피드백을 30건씩 묶어 다 분류할 때까지 (한 번 실행에 최대 10묶음). AI 호출 동안은 트랜잭션을 잡지 않음
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FeedbackClassifyWorker {

    static final int BATCH = 30;
    private static final int MAX_BATCHES = 10;
    private static final String FAILED = "피드백을 분류하는 중 문제가 생겼습니다. 다시 시도해 주세요.";

    private final FeedbackRepository feedbackRepository;
    private final AiJobRepository aiJobRepository;
    private final FeedbackClassifier feedbackClassifier;
    private final AiJobLauncher aiJobLauncher;
    private final TransactionTemplate transactionTemplate;

    public record FeedbackClassifyRequested(Long jobId) {
    }

    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    public void hourly() {
        feedbackRepository.projectsWithUnclassified().forEach(this::start);
    }

    /**
     * 이미 대기 · 진행 중인 분류 작업이 있으면 만들지 않음
     */
    public void start(Long projectId) {
        Long jobId = transactionTemplate.execute(status -> {
            if (aiJobRepository.existsByProjectIdAndKindAndStatusIn(projectId, AiJobKind.FEEDBACK_CLASSIFY,
                    List.of(AiJobStatus.QUEUED, AiJobStatus.RUNNING))) {
                return null;
            }
            return aiJobRepository.save(AiJob.queue(projectId, AiJobKind.FEEDBACK_CLASSIFY, null)).getId();
        });
        if (jobId != null) {
            aiJobLauncher.launch(jobId, () -> run(jobId));
        }
    }

    public void run(Long jobId) {
        try {
            Long projectId = transactionTemplate.execute(status -> {
                AiJob job = job(jobId);
                job.start();
                return job.getProjectId();
            });
            int classified = 0;
            for (int i = 0; i < MAX_BATCHES; i++) {
                List<Unclassified> batch = feedbackRepository.unclassified(projectId, BATCH);
                if (batch.isEmpty()) {
                    break;
                }
                List<Result> results = feedbackClassifier.classify(feedbackRepository.topicNames(projectId), batch);
                transactionTemplate.executeWithoutResult(status -> {
                    feedbackRepository.countClassifyAttempt(batch.stream().map(Unclassified::feedbackId).toList());
                    save(projectId, results);
                });
                classified += results.size();
                if (results.isEmpty()) {
                    break; // 답이 모두 틀리면 같은 묶음을 계속 묻지 않음
                }
            }
            transactionTemplate.executeWithoutResult(status -> job(jobId).finish(LocalDateTime.now()));
            log.info("피드백 분류: projectId={} classified={}", projectId, classified);
        } catch (RuntimeException e) {
            log.error("피드백 분류 실패: jobId={}", jobId, e);
            transactionTemplate.executeWithoutResult(status -> job(jobId).fail(FAILED, LocalDateTime.now()));
        }
    }

    private void save(Long projectId, List<Result> results) {
        for (Result result : results) {
            if (result.spam()) {
                feedbackRepository.markSpam(result.feedbackId());
            } else {
                feedbackRepository.classify(result.feedbackId(), result.category(),
                        feedbackRepository.topicId(projectId, result.topic()));
            }
        }
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }
}
