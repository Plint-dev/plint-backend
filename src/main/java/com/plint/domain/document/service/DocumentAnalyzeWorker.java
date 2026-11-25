package com.plint.domain.document.service;

import java.time.LocalDateTime;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.ai.service.AiJobLauncher;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentChunkRepository;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.service.DocumentAnalyzeService.DocumentAnalyzeRequested;
import com.plint.domain.document.service.DocumentSegmenter.Segmented;
import com.plint.domain.ai.service.AiJobProgress;
import com.plint.domain.issue.service.AiIssueCreator;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.domain.requirement.repository.ConflictCandidateRepository;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Judgment;
import com.plint.domain.requirement.repository.RequirementWriteRepository;
import com.plint.domain.requirement.service.ConflictJudge;
import com.plint.domain.requirement.service.RequirementExtractor;
import com.plint.domain.requirement.service.RequirementExtractor.Extracted;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 기획서 분석 작업 실행 (① 업로드 직후): 나누기(섹션 → 조각 → 문장) → 요구사항 추출(분야 · 우선순위 추천)
 * → 요구사항 임베딩 → 충돌 후보 쌍 찾기 → 충돌 판정 (유형 · 심각도 · 근거) → 충돌을 AI 이슈로.
 * 충돌 탐지(#23)는 이 뒤에 이어 붙임. AI 호출 동안은 트랜잭션을 잡지 않음
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentAnalyzeWorker {

    private static final String SEGMENT_FAILED = "기획서를 나누는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final String EXTRACT_FAILED = "요구사항을 뽑는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final String EMBED_FAILED = "요구사항을 비교할 준비를 하는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final String CANDIDATE_FAILED = "충돌 후보를 찾는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final String JUDGE_FAILED = "충돌을 판정하는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final String ISSUE_FAILED = "찾은 충돌로 이슈를 만드는 중 문제가 생겼습니다. 다시 시도해 주세요.";

    private final AiJobRepository aiJobRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final ProjectRepository projectRepository;
    private final RequirementExtractor requirementExtractor;
    private final RequirementWriteRepository requirementWriteRepository;
    private final OpenAiEmbeddingClient embeddingClient;
    private final ConflictCandidateRepository conflictCandidateRepository;
    private final ConflictJudge conflictJudge;
    private final AiIssueCreator aiIssueCreator;
    private final AiJobProgress aiJobProgress;
    private final TransactionTemplate transactionTemplate;
    private final AiJobLauncher aiJobLauncher;
    private final ObjectMapper objectMapper;

    // 작업 커밋 뒤 AI 실행기로 (대기열이 꽉 차면 작업을 바로 실패로)
    @TransactionalEventListener
    public void onRequested(DocumentAnalyzeRequested event) {
        aiJobLauncher.launch(event.jobId(), () -> run(event.jobId()));
    }

    public void run(Long jobId) {
        String failedMessage = SEGMENT_FAILED;
        try {
            transactionTemplate.executeWithoutResult(status -> job(jobId).start());
            Segmenting segmenting = transactionTemplate.execute(status -> segment(job(jobId)));
            Long versionId = segmenting.versionId();
            // 진행률: 문단 나누기 5 → 요구사항 추출 ~50 → 임베딩 60 → 후보 65 → 충돌 판정 ~95 → 끝 100
            aiJobProgress.update(jobId, 5);

            failedMessage = EXTRACT_FAILED;
            List<Extracted> requirements = requirementExtractor.extract(
                    documentChunkRepository.findWithSentences(versionId), segmenting.documentTitle(),
                    aiJobProgress.range(jobId, 5, 50));

            failedMessage = EMBED_FAILED;
            List<float[]> embeddings = embeddingClient.embed(requirements.stream().map(Extracted::text).toList());

            transactionTemplate.executeWithoutResult(status -> requirementWriteRepository.replaceAiExtracted(
                    job(jobId).getProjectId(), versionId, requirements, embeddings));
            aiJobProgress.update(jobId, 60);

            failedMessage = CANDIDATE_FAILED;
            Integer candidates = transactionTemplate.execute(status -> conflictCandidateRepository.replace(versionId));
            aiJobProgress.update(jobId, 65);

            failedMessage = JUDGE_FAILED;
            List<Judgment> judgments = conflictJudge.judge(conflictCandidateRepository.findPairs(versionId),
                    aiJobProgress.range(jobId, 65, 95));
            long conflicts = judgments.stream().filter(judgment -> !"NONE".equals(judgment.verdict())).count();
            log.info("충돌 판정: versionId={} requirements={} candidates={} judged={} conflicts={}",
                    versionId, requirements.size(), candidates, judgments.size(), conflicts);

            failedMessage = ISSUE_FAILED;
            transactionTemplate.executeWithoutResult(status -> {
                conflictCandidateRepository.saveJudgments(judgments);
                AiJob job = job(jobId);
                int issues = aiIssueCreator.createFromConflicts(job.getProjectId(), versionId);
                log.info("AI 이슈: versionId={} issues={}", versionId, issues);
                version(job).finishAnalyzing();
                job.finish(LocalDateTime.now());
            });
        } catch (RuntimeException e) {
            log.error("기획서 분석 실패: jobId={}", jobId, e);
            String message = failedMessage;
            transactionTemplate.executeWithoutResult(status -> {
                AiJob job = job(jobId);
                version(job).failAnalyzing();
                job.fail(message, LocalDateTime.now());
            });
        }
    }

    private record Segmenting(Long versionId, String documentTitle) {
    }

    private Segmenting segment(AiJob job) {
        DocumentVersion version = version(job);
        String title = projectRepository.findById(version.getProjectId()).orElseThrow().getName();
        Segmented segmented = DocumentSegmenter.segment(version.getContent(), title, objectMapper);
        documentChunkRepository.replace(version.getId(), segmented.chunks());
        return new Segmenting(version.getId(), title);
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }

    private DocumentVersion version(AiJob job) {
        return documentVersionRepository.findById(job.getTargetId()).orElseThrow();
    }
}
