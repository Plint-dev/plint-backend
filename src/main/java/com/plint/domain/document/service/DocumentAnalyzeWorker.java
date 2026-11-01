package com.plint.domain.document.service;

import java.time.LocalDateTime;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentChunkRepository;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.service.DocumentAnalyzeService.DocumentAnalyzeRequested;
import com.plint.domain.document.service.DocumentSegmenter.Segmented;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.global.config.AsyncConfig;

/**
 * 기획서 분석 작업 실행. 지금은 ① 업로드 직후의 나누기 단계(섹션 → 조각 → 문장)까지,
 * 요구사항 추출(#15) · 충돌 탐지(#23)는 이 뒤에 이어 붙임
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentAnalyzeWorker {

    private static final String FAILED_MESSAGE = "기획서를 나누는 중 문제가 생겼습니다. 다시 시도해 주세요.";

    private final AiJobRepository aiJobRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final ProjectRepository projectRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    @Async(AsyncConfig.AI_EXECUTOR)
    @TransactionalEventListener
    public void onRequested(DocumentAnalyzeRequested event) {
        run(event.jobId());
    }

    public void run(Long jobId) {
        try {
            transactionTemplate.executeWithoutResult(status -> job(jobId).start());
            transactionTemplate.executeWithoutResult(status -> segment(job(jobId)));
            transactionTemplate.executeWithoutResult(status -> {
                AiJob job = job(jobId);
                version(job).finishAnalyzing();
                job.finish(LocalDateTime.now());
            });
        } catch (RuntimeException e) {
            log.error("기획서 분석 실패: jobId={}", jobId, e);
            transactionTemplate.executeWithoutResult(status -> {
                AiJob job = job(jobId);
                version(job).failAnalyzing();
                job.fail(FAILED_MESSAGE, LocalDateTime.now());
            });
        }
    }

    private void segment(AiJob job) {
        DocumentVersion version = version(job);
        String title = projectRepository.findById(version.getProjectId()).orElseThrow().getName();
        Segmented segmented = DocumentSegmenter.segment(version.getContent(), title, objectMapper);
        documentChunkRepository.replace(version.getId(), segmented.chunks());
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }

    private DocumentVersion version(AiJob job) {
        return documentVersionRepository.findById(job.getTargetId()).orElseThrow();
    }
}
