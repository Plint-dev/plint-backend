package com.plint.domain.requirement.service;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.entity.DocumentSource;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.repository.DocumentChunkRepository;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.service.DocumentSegmenter;
import com.plint.domain.document.service.SameDayMinorVersion;
import com.plint.domain.requirement.dto.RequirementAddRequest;
import com.plint.domain.requirement.dto.RequirementAddResponse;
import com.plint.domain.requirement.dto.RequirementPrecheckRequest;
import com.plint.domain.requirement.dto.RequirementPrecheckResponse;
import com.plint.domain.requirement.repository.RequirementAddRepository;
import com.plint.domain.requirement.repository.RequirementAddRepository.Added;
import com.plint.domain.requirement.repository.RequirementAddRepository.Latest;
import com.plint.domain.requirement.repository.RequirementAddRepository.Nearby;
import com.plint.domain.requirement.repository.RequirementWriteRepository;
import com.plint.domain.task.service.TaskUpdateLauncher;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;
import com.plint.infra.ai.ClaudeClient;
import com.plint.infra.ai.OpenAiEmbeddingClient;

/**
 * 원문에서 요구사항 추가 (REQ-04) · 사전 충돌 검사 (REQ-05) · 추가 되돌리기 (REQ-06). 기획 직무만 (관리자가 아니어도).
 * 추가한 요구사항은 그날의 작은 버전(source MANUAL_ADD)에 들어가고, 그 버전으로 태스크 갱신안(REQ_ADDED)을 다시 만듦.
 * 검사 때 만든 임베딩 · 판정은 잠깐 기억해 두었다가 추가할 때 다시 씀
 */
@Slf4j
@Service
public class RequirementAddService {

    public static final long UNDO_SECONDS = 3;

    private static final Set<String> FIELDS = Set.of("POLICY", "UX", "TECH");
    private static final int TEXT_LIMIT = 1000;
    private static final int REASON_LIMIT = 500;
    private static final int CACHE_SIZE = 200;
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);
    private static final long MAX_TOKENS = 500;

    private final RequirementAddRepository requirementAddRepository;
    private final RequirementWriteRepository requirementWriteRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final TaskUpdateLauncher taskUpdateLauncher;
    private final TeamPermission teamPermission;
    private final OpenAiEmbeddingClient embeddingClient;
    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final JdbcClient jdbcClient;
    private final SameDayMinorVersion sameDayMinorVersion;

    // 프로젝트 + 문장 → 검사 결과 (최근 것만)
    private final Map<String, Checked> checked = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Checked> eldest) {
                    return size() > CACHE_SIZE;
                }
            });

    public RequirementAddService(RequirementAddRepository requirementAddRepository,
                                 RequirementWriteRepository requirementWriteRepository,
                                 DocumentVersionRepository documentVersionRepository,
                                 DocumentChunkRepository documentChunkRepository,
                                 TaskUpdateLauncher taskUpdateLauncher, TeamPermission teamPermission,
                                 OpenAiEmbeddingClient embeddingClient, ClaudeClient claudeClient,
                                 ObjectMapper objectMapper, TransactionTemplate transactionTemplate,
                                 JdbcClient jdbcClient, SameDayMinorVersion sameDayMinorVersion) {
        this.requirementAddRepository = requirementAddRepository;
        this.requirementWriteRepository = requirementWriteRepository;
        this.documentVersionRepository = documentVersionRepository;
        this.documentChunkRepository = documentChunkRepository;
        this.taskUpdateLauncher = taskUpdateLauncher;
        this.teamPermission = teamPermission;
        this.embeddingClient = embeddingClient;
        this.claudeClient = claudeClient;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.jdbcClient = jdbcClient;
        this.sameDayMinorVersion = sameDayMinorVersion;
    }

    /**
     * @param versionId 검사한 최신 버전 (버전이 바뀌면 다시 검사)
     */
    private record Checked(Long versionId, float[] embedding, RequirementPrecheckResponse result, Instant at) {
    }

    /**
     * 쓰는 중인 문장을 최신 버전의 가까운 요구사항(유사도 0.5 이상 5개)과 AI 한 번으로 비교
     */
    public RequirementPrecheckResponse precheck(Long userId, Long projectId, RequirementPrecheckRequest request) {
        requirePlanner(userId, projectId);
        String text = text(request == null ? null : request.text());
        return check(projectId, readyLatest(projectId).versionId(), text).result();
    }

    /**
     * 충돌하면 추가하지 않음. 최신 버전이 오늘 결정 · 원문 추가로 생긴 작은 버전이고 이어 써도 안전하면 그 버전에,
     * 아니면 작은 버전을 새로 만들어 넣음
     */
    public RequirementAddResponse add(Long userId, Long projectId, RequirementAddRequest request) {
        requirePlanner(userId, projectId);
        if (request == null) {
            throw invalid("추가할 요구사항을 보내 주세요.");
        }
        String text = text(request.text());
        String reason = request.reason() == null ? "" : request.reason().strip();
        if (reason.isEmpty()) {
            throw invalid("추가 이유를 입력해 주세요.");
        }
        if (reason.length() > REASON_LIMIT) {
            throw invalid("추가 이유는 " + REASON_LIMIT + "자까지 쓸 수 있어요.");
        }
        List<String> fields = request.fields() == null ? List.of() : request.fields().stream().distinct().toList();
        if (fields.isEmpty() || !FIELDS.containsAll(fields)) {
            throw invalid("fields는 POLICY / UX / TECH 중 하나 이상 보내 주세요.");
        }
        if (request.versionId() == null || request.start() == null || request.end() == null
                || request.start() < 0 || request.end() <= request.start()) {
            throw invalid("versionId와 원문 위치(start < end)를 보내 주세요.");
        }
        if (request.contentRevision() == null) {
            throw invalid("contentRevision(버전 원문 조회의 원문 번호)을 보내 주세요.");
        }
        Latest latest = readyLatest(projectId);
        if (!latest.versionId().equals(request.versionId())) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_LATEST_VERSION, "최신 버전에서만 요구사항을 추가할 수 있습니다.");
        }
        Checked check = check(projectId, latest.versionId(), text);
        if (check.result().conflict()) {
            throw new BusinessException(ErrorCode.REQ_409_CONFLICT);
        }
        return transactionTemplate.execute(status -> write(userId, projectId, request, text, reason, fields,
                check.embedding()));
    }

    /**
     * 추가하고 3초 안에만. 요구사항을 지우고, 그 버전에 원문 추가가 더 없으면 버전도 지움
     */
    public void undo(Long userId, Long requirementId) {
        Added added = requirementAddRepository.find(requirementId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REQ_404_NOT_FOUND));
        requirePlanner(userId, added.projectId());
        if (!"MANUAL".equals(added.createdVia())
                || OffsetDateTime.now().isAfter(added.createdAt().plusSeconds(UNDO_SECONDS))) {
            throw new BusinessException(ErrorCode.REQ_409_UNDO_EXPIRED);
        }
        transactionTemplate.executeWithoutResult(status -> {
            lockProject(added.projectId());
            Long versionId = requirementAddRepository.firstVersion(requirementId);
            Latest latest = requirementAddRepository.latest(added.projectId()).orElseThrow();
            if (!latest.versionId().equals(versionId)) {
                throw new BusinessException(ErrorCode.REQ_409_UNDO_EXPIRED);
            }
            requirementAddRepository.deletePendingTaskUpdates(versionId);
            requirementAddRepository.delete(requirementId);
            // 같은 날 결정도 이 버전에 반영됐으면 원문이 바뀌었으니 버전은 남김
            if (requirementAddRepository.addedIn(versionId) == 0
                    && DocumentSource.MANUAL_ADD.name().equals(latest.source())
                    && !requirementAddRepository.hasAppliedDecision(versionId)) {
                requirementAddRepository.deleteVersion(versionId);
            } else {
                taskUpdateLauncher.queue(added.projectId(), versionId, "REQ_ADDED");
            }
        });
    }

    private RequirementAddResponse write(Long userId, Long projectId, RequirementAddRequest request, String text,
                                         String reason, List<String> fields, float[] embedding) {
        String projectName = lockProject(projectId);
        Latest latest = readyLatest(projectId);
        if (!latest.versionId().equals(request.versionId())) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_LATEST_VERSION, "최신 버전에서만 요구사항을 추가할 수 있습니다.");
        }
        DocumentVersion base = documentVersionRepository.findById(latest.versionId()).orElseThrow();
        // 같은 버전이라도 화면을 연 뒤 같은 날 결정이 원문을 고쳤으면 start/end가 밀렸으니 다시 받게
        if (base.getContentRevision() != request.contentRevision()) {
            throw new BusinessException(ErrorCode.REQ_409_CONTENT_CHANGED);
        }
        DocumentVersion target;
        // 오늘(KST) 결정 · 직접 추가로 생긴 작은 버전이고 이어서 고쳐도 안전하면 그 버전에 (SameDayMinorVersion)
        if (sameDayMinorVersion.reusable(base)) {
            target = base;
            sameDayMinorVersion.deletePendingTaskUpdates(target.getId());
        } else {
            target = documentVersionRepository.save(
                    DocumentVersion.nextMinor(base, DocumentSource.MANUAL_ADD, base.getContent(), userId));
            documentChunkRepository.replace(target.getId(),
                    DocumentSegmenter.segment(base.getContent(), projectName, objectMapper).chunks());
            requirementWriteRepository.copyRevisions(base.getId(), target.getId(), Map.of(),
                    (requirementId, offsets) -> offsets);
        }

        String sectionPath = requirementAddRepository.sectionPath(target.getId(), request.start());
        String section = sectionPath == null ? null : RequirementExtractor.sectionTitle(sectionPath, projectName);
        Long requirementId = requirementAddRepository.insert(projectId, fields, reason);
        requirementAddRepository.insertRevision(requirementId, target.getId(), section, text, request.start(),
                request.end(), RequirementWriteRepository.vectorLiteral(embedding));
        taskUpdateLauncher.queue(projectId, target.getId(), "REQ_ADDED");

        Added added = requirementAddRepository.find(requirementId).orElseThrow();
        return new RequirementAddResponse(requirementId, "R-%02d".formatted(added.reqNo()), target.getId(),
                target.label(), added.createdAt().plusSeconds(UNDO_SECONDS).atZoneSameInstant(KstTime.ZONE)
                .toOffsetDateTime());
    }

    private Checked check(Long projectId, Long versionId, String text) {
        String key = projectId + "\n" + text;
        Checked cached = checked.get(key);
        if (cached != null && cached.versionId().equals(versionId)
                && cached.at().plus(CACHE_TTL).isAfter(Instant.now())) {
            return cached;
        }
        try {
            float[] embedding = embeddingClient.embed(List.of(text)).getFirst();
            List<Nearby> nearby = requirementAddRepository.nearby(versionId,
                    RequirementWriteRepository.vectorLiteral(embedding));
            RequirementPrecheckResponse result = nearby.isEmpty() ? RequirementPrecheckResponse.none()
                    : judge(text, nearby);
            Checked check = new Checked(versionId, embedding, result, Instant.now());
            checked.put(key, check);
            return check;
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("요구사항 사전 충돌 검사 실패: projectId={}", projectId, e);
            throw new BusinessException(ErrorCode.AI_502_FAILED);
        }
    }

    // 답을 읽을 수 없거나 없는 R-번호를 가리키면 충돌 아님으로 봄 (추가를 막지 않게)
    private RequirementPrecheckResponse judge(String text, List<Nearby> nearby) {
        String answer = claudeClient.askJson(RequirementPrecheckPrompt.SYSTEM,
                RequirementPrecheckPrompt.user(text, nearby), RequirementPrecheckPrompt.SCHEMA, MAX_TOKENS);
        JsonNode json;
        try {
            json = objectMapper.readTree(answer);
        } catch (JacksonException e) {
            log.warn("사전 충돌 검사 답을 읽지 못함: {}", e.getMessage());
            return RequirementPrecheckResponse.none();
        }
        if (!json.path("conflict").asBoolean(false)) {
            return RequirementPrecheckResponse.none();
        }
        String label = json.path("requirement").asString("").strip();
        return nearby.stream()
                .filter(requirement -> requirement.label().equals(label))
                .findFirst()
                .map(requirement -> new RequirementPrecheckResponse(true,
                        new RequirementPrecheckResponse.With(requirement.requirementId(), requirement.label(),
                                requirement.text()), blankToNull(json.path("reason").asString("").strip())))
                .orElse(RequirementPrecheckResponse.none());
    }

    private Latest readyLatest(Long projectId) {
        Latest latest = requirementAddRepository.latest(projectId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
        if (!"READY".equals(latest.status())) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_ANALYZED);
        }
        return latest;
    }

    // 같은 프로젝트의 작은 버전 번호 · 요구사항 번호가 겹치지 않게
    private String lockProject(Long projectId) {
        return jdbcClient.sql("SELECT name FROM projects WHERE project_id = :id FOR UPDATE")
                .param("id", projectId)
                .query(String.class)
                .single();
    }

    private TeamMembership requirePlanner(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        if (!membership.hasJob(Job.PLANNER)) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "기획 직무만 요구사항을 추가할 수 있습니다.");
        }
        return membership;
    }

    private static String text(String value) {
        String text = value == null ? "" : value.strip();
        if (text.isEmpty()) {
            throw invalid("요구사항 문장을 입력해 주세요.");
        }
        if (text.length() > TEXT_LIMIT) {
            throw invalid("요구사항 문장은 " + TEXT_LIMIT + "자까지 쓸 수 있어요.");
        }
        return text;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
