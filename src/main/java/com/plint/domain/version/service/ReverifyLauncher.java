package com.plint.domain.version.service;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.repository.AiJobRepository;

/**
 * 재검사 작업(REVERIFY) 만들기. 호출하는 쪽 트랜잭션이 커밋되면 ReverifyWorker가 시작
 */
@Component
@RequiredArgsConstructor
public class ReverifyLauncher {

    private final AiJobRepository aiJobRepository;
    private final ApplicationEventPublisher eventPublisher;

    public record ReverifyRequested(Long jobId) {
    }

    public AiJob queue(Long projectId, Long versionId) {
        AiJob job = aiJobRepository.save(AiJob.queue(projectId, AiJobKind.REVERIFY, versionId));
        eventPublisher.publishEvent(new ReverifyRequested(job.getId()));
        return job;
    }
}
