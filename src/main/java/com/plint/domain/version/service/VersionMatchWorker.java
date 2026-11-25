package com.plint.domain.version.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.ai.service.AiJobProgress;
import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.ai.service.AiJobLauncher;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentChunkRepository;
import com.plint.domain.document.repository.DocumentChunkRepository.StoredChunk;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.service.DocumentSegmenter;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.domain.requirement.service.RequirementExtractor;
import com.plint.domain.requirement.service.RequirementExtractor.Extracted;
import com.plint.domain.task.service.TaskUpdateLauncher;
import com.plint.domain.version.repository.VersionMatchRepository;
import com.plint.domain.version.repository.VersionMatchRepository.Revision;
import com.plint.domain.version.service.VersionMatchJudge.Verdict;
import com.plint.domain.version.service.VersionMatchPlan.Carried;
import com.plint.domain.version.service.VersionMatchPlan.Carry;
import com.plint.domain.version.service.VersionMatchPlan.Pair;
import com.plint.domain.version.service.VersionMatchPlan.Pairing;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 새 큰 버전 분석 (VERSION_MATCH, #34): 나누기 → 안 바뀐 문단의 요구사항은 그대로 옮김 → 바뀐 문단만 요구사항 추출
 * → 남은 옛 문장과 유사도로 짝짓기 (0.9 이상 고친 것 / 0.6 미만 새 문장 · 지운 문장 / 중간은 일부만 고친 문장이면 고친 것,
 * 나머지는 LLM, 확신 0.7 미만만 사람 확인).
 * 사람이 확인할 짝이 없으면 바로 확인 완료(DOC-13과 같은 처리), 있으면 MATCHING으로 두고 올린 사람에게 알림.
 * AI 호출 동안은 트랜잭션을 잡지 않음
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VersionMatchWorker {

    private static final String SEGMENT_FAILED = "기획서를 나누는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final String EXTRACT_FAILED = "바뀐 부분의 요구사항을 뽑는 중 문제가 생겼습니다. 다시 시도해 주세요.";
    private static final String MATCH_FAILED = "앞 버전과 요구사항을 짝짓는 중 문제가 생겼습니다. 다시 시도해 주세요.";

    private final AiJobRepository aiJobRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final ProjectRepository projectRepository;
    private final VersionMatchRepository versionMatchRepository;
    private final RequirementExtractor requirementExtractor;
    private final OpenAiEmbeddingClient embeddingClient;
    private final VersionMatchJudge versionMatchJudge;
    private final VersionMatchCompleter versionMatchCompleter;
    private final TaskUpdateLauncher taskUpdateLauncher;
    private final NotificationRepository notificationRepository;
    private final AiJobLauncher aiJobLauncher;
    private final TransactionTemplate transactionTemplate;
    private final AiJobProgress aiJobProgress;
    private final ObjectMapper objectMapper;

    /**
     * 작업 커밋 뒤 실행하라는 신호
     */
    public record VersionMatchRequested(Long jobId) {
    }

    @TransactionalEventListener
    public void onRequested(VersionMatchRequested event) {
        aiJobLauncher.launch(event.jobId(), () -> run(event.jobId()));
    }

    public void run(Long jobId) {
        String failedMessage = SEGMENT_FAILED;
        try {
            Target target = transactionTemplate.execute(status -> prepare(job(jobId)));

            Carry carry = VersionMatchPlan.carry(documentChunkRepository.findTexts(target.baseId()),
                    documentChunkRepository.findTexts(target.versionId()), versionMatchRepository.revisions(target.baseId()));
            Set<Integer> changedSeqs = carry.changedChunks();
            List<StoredChunk> changed = documentChunkRepository.findWithSentences(target.versionId()).stream()
                    .filter(chunk -> changedSeqs.contains(chunk.seq()))
                    .toList();

            // 진행률: 준비 10 → 바뀐 문단 추출 ~60 → 임베딩 70 → 짝 판정 90 → 끝 100
            aiJobProgress.update(jobId, 10);
            failedMessage = EXTRACT_FAILED;
            List<Extracted> extracted = changed.isEmpty() ? List.of()
                    : requirementExtractor.extract(changed, target.title(), aiJobProgress.range(jobId, 10, 60));
            List<float[]> embeddings = extracted.isEmpty() ? List.of()
                    : embeddingClient.embed(extracted.stream().map(Extracted::text).toList());
            aiJobProgress.update(jobId, 70);

            failedMessage = MATCH_FAILED;
            List<Revision> pool = carry.oldPool();
            Pairing pairing = VersionMatchPlan.pair(pool.stream().map(Revision::embedding).toList(), embeddings);
            // 일부만 고친 문장은 LLM에 묻지 않고 같은 요구사항으로
            List<Pair> middle = pairing.pairs().stream()
                    .filter(pair -> pair.similarity() < VersionMatchPlan.SAME_THRESHOLD)
                    .filter(pair -> !VersionMatchPlan.isLocalEdit(pool.get(pair.oldIndex()).text(),
                            extracted.get(pair.newIndex()).text()))
                    .toList();
            List<Verdict> verdicts = middle.isEmpty() ? List.of() : versionMatchJudge.judge(middle.stream()
                    .map(pair -> new VersionMatchPrompt.Pair(extracted.get(pair.newIndex()).sectionTitle(),
                            pool.get(pair.oldIndex()).text(), extracted.get(pair.newIndex()).text()))
                    .toList());

            aiJobProgress.update(jobId, 90);
            Matched matched = new Matched(carry.carried(), pool, extracted, embeddings, pairing, middle, verdicts);
            transactionTemplate.executeWithoutResult(status -> save(jobId, target, matched));
        } catch (RuntimeException e) {
            log.error("새 버전 매칭 실패: jobId={}", jobId, e);
            String message = failedMessage;
            transactionTemplate.executeWithoutResult(status -> {
                AiJob job = job(jobId);
                version(job).failAnalyzing();
                job.fail(message, LocalDateTime.now());
            });
        }
    }

    private record Target(Long projectId, Long versionId, Long baseId, String title) {
    }

    private record Matched(List<Carried> carried, List<Revision> pool, List<Extracted> extracted,
                           List<float[]> embeddings, Pairing pairing, List<Pair> middle, List<Verdict> verdicts) {
    }

    private Target prepare(AiJob job) {
        job.start();
        DocumentVersion version = version(job);
        Long baseId = versionMatchRepository.previousReady(version.getProjectId(), version.getMajor(), version.getMinor())
                .orElseThrow(() -> new IllegalStateException("앞 버전이 없음: versionId=" + version.getId()));
        String title = projectRepository.findById(version.getProjectId()).orElseThrow().getName();
        documentChunkRepository.replace(version.getId(),
                DocumentSegmenter.segment(version.getContent(), title, objectMapper).chunks());
        return new Target(version.getProjectId(), version.getId(), baseId, title);
    }

    private void save(Long jobId, Target target, Matched matched) {
        AiJob job = job(jobId);
        DocumentVersion version = documentVersionRepository.findByIdForUpdate(target.versionId()).orElseThrow();
        // 새 요구사항 번호가 겹치지 않게
        projectRepository.findByIdForUpdate(target.projectId()).orElseThrow();
        Long versionId = target.versionId();

        for (Carried carried : matched.carried()) {
            Long newId = versionMatchRepository.copyRevision(carried.revision().revisionId(), versionId,
                    carried.start(), carried.end());
            versionMatchRepository.insertMatch(versionId, carried.revision().revisionId(), newId, "SAME", 1.0,
                    false, null);
        }

        List<Integer> deletedOld = new ArrayList<>(matched.pairing().unpairedOld());
        List<Integer> addedNew = new ArrayList<>(matched.pairing().unpairedNew());
        int reviews = 0;
        for (Pair pair : matched.pairing().pairs()) {
            Revision old = matched.pool().get(pair.oldIndex());
            int middleIndex = matched.middle().indexOf(pair);
            if (middleIndex < 0) {
                saveSame(versionId, old, matched, pair);
                continue;
            }
            Verdict verdict = matched.verdicts().get(middleIndex);
            if (verdict.confidence() >= VersionMatchPlan.CONFIDENT) {
                if ("SAME_EDITED".equals(verdict.choice())) {
                    saveSame(versionId, old, matched, pair);
                } else {
                    Long newRevision = saveNew(target.projectId(), versionId, matched, pair.newIndex());
                    versionMatchRepository.insertMatch(versionId, null, newRevision, "ADDED", pair.similarity(),
                            false, null);
                    versionMatchRepository.insertMatch(versionId, old.revisionId(), null, "DELETED", pair.similarity(),
                            false, "NEW");
                }
                continue;
            }
            // 사람 확인: AI가 고른 쪽으로 미리 저장해 두고, 다르게 고르면 확인 완료 때 옮김
            Long newRevision = "SAME_EDITED".equals(verdict.choice())
                    ? insertUnder(old.requirementId(), versionId, matched, pair.newIndex())
                    : saveNew(target.projectId(), versionId, matched, pair.newIndex());
            versionMatchRepository.insertMatch(versionId, old.revisionId(), newRevision, "MODIFIED", pair.similarity(),
                    true, verdict.choice());
            reviews++;
        }
        for (int newIndex : addedNew) {
            Long newRevision = saveNew(target.projectId(), versionId, matched, newIndex);
            versionMatchRepository.insertMatch(versionId, null, newRevision, "ADDED", null, false, null);
        }
        for (int oldIndex : deletedOld) {
            versionMatchRepository.insertMatch(versionId, matched.pool().get(oldIndex).revisionId(), null, "DELETED",
                    null, false, null);
        }

        if (reviews == 0) {
            // 사람이 확인할 항목이 없으면 바로 확인 완료. 확인 완료(DOC-13)와 같이 바뀐 요구사항으로 태스크 갱신안도 만듦
            versionMatchCompleter.complete(version);
            taskUpdateLauncher.queue(target.projectId(), versionId, "NEW_VERSION");
        } else {
            version.waitForMatchCheck();
            notificationRepository.save(version.getCreatedBy(), teamOf(target.projectId()), "VERSION_CHECK_NEEDED",
                    Map.of("versionId", versionId, "version", version.label(), "remaining", reviews,
                            "projectId", target.projectId()));
        }
        job.finish(LocalDateTime.now());
        log.info("새 버전 매칭: versionId={} carried={} extracted={} pairs={} reviews={}", versionId,
                matched.carried().size(), matched.extracted().size(), matched.pairing().pairs().size(), reviews);
    }

    // 같은 요구사항을 고친 것 (문장이 같으면 SAME)
    private void saveSame(Long versionId, Revision old, Matched matched, Pair pair) {
        Long newRevision = insertUnder(old.requirementId(), versionId, matched, pair.newIndex());
        String type = old.text().strip().equals(matched.extracted().get(pair.newIndex()).text().strip())
                ? "SAME" : "MODIFIED";
        versionMatchRepository.insertMatch(versionId, old.revisionId(), newRevision, type, pair.similarity(), false,
                null);
    }

    private Long saveNew(Long projectId, Long versionId, Matched matched, int newIndex) {
        Extracted extracted = matched.extracted().get(newIndex);
        Long requirementId = versionMatchRepository.newRequirement(projectId, extracted.fields(), extracted.priority());
        return insertUnder(requirementId, versionId, matched, newIndex);
    }

    private Long insertUnder(Long requirementId, Long versionId, Matched matched, int newIndex) {
        Extracted extracted = matched.extracted().get(newIndex);
        return versionMatchRepository.insertRevision(requirementId, versionId, extracted.sectionTitle(),
                extracted.text(), extracted.start(), extracted.end(), matched.embeddings().get(newIndex));
    }

    private Long teamOf(Long projectId) {
        return projectRepository.findById(projectId).orElseThrow().getTeamId();
    }

    private AiJob job(Long jobId) {
        return aiJobRepository.findById(jobId).orElseThrow();
    }

    private DocumentVersion version(AiJob job) {
        return documentVersionRepository.findById(job.getTargetId()).orElseThrow();
    }
}
