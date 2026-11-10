package com.plint.domain.decision.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.entity.DocumentSource;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.entity.DocumentVersionStatus;
import com.plint.domain.document.repository.DocumentChunkRepository;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.service.ContentPatch;
import com.plint.domain.document.service.ContentPatch.PatchException;
import com.plint.domain.document.service.ContentPatch.Replacement;
import com.plint.domain.document.service.DocumentSegmenter;
import com.plint.domain.requirement.repository.RequirementWriteRepository;
import com.plint.domain.requirement.repository.RequirementWriteRepository.RevisedText;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 승인된 수정안을 최신 원문에 반영해 작은 버전(v2 → v2.1)을 만듦.
 * 요구사항 위치의 원문을 바꾼 문장으로 교체하고, 모든 요구사항 문장을 새 버전으로 옮김 (바뀐 요구사항은 문장 · 임베딩도).
 * 새 버전의 조각 · 문장도 다시 나눠 둠 (AI 없이)
 */
@Component
@RequiredArgsConstructor
class DecisionApplier {

    private final DocumentVersionRepository documentVersionRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final RequirementWriteRepository requirementWriteRepository;
    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    /**
     * @param reqNo 오류 문구용 (R-01)
     */
    record Change(Long requirementId, int reqNo, String afterText, float[] embedding) {
    }

    /**
     * 호출하는 쪽 트랜잭션 안에서. 같은 프로젝트의 작은 버전 번호가 겹치지 않게 프로젝트를 잠금
     */
    DocumentVersion apply(Long projectId, Long userId, List<Change> changes) {
        String projectName = jdbcClient.sql("SELECT name FROM projects WHERE project_id = :id FOR UPDATE")
                .param("id", projectId)
                .query(String.class)
                .single();
        DocumentVersion base = documentVersionRepository.findFirstByProjectIdOrderByMajorDescMinorDesc(projectId)
                .filter(version -> version.getStatus() == DocumentVersionStatus.READY)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_409_NOT_ANALYZED,
                        "최신 기획서 버전의 분석이 끝나지 않아 수정안을 반영할 수 없습니다. 분석이 끝난 뒤 다시 승인해 주세요."));

        Map<Long, Change> byRequirement = new HashMap<>();
        changes.forEach(change -> byRequirement.put(change.requirementId(), change));
        List<Replacement> replacements = changes.stream()
                .map(change -> replacement(base.getId(), change))
                .toList();
        ContentPatch.Result patched;
        try {
            patched = ContentPatch.apply(base.getContent(), replacements, objectMapper);
        } catch (PatchException e) {
            throw cannotLocate(byRequirement.get(e.key()));
        }

        DocumentVersion version = documentVersionRepository.save(
                DocumentVersion.nextMinor(base, DocumentSource.DECISION, patched.content(), userId));
        documentChunkRepository.replace(version.getId(),
                DocumentSegmenter.segment(patched.content(), projectName, objectMapper).chunks());

        Map<Long, RevisedText> revised = new HashMap<>();
        changes.forEach(change -> revised.put(change.requirementId(),
                new RevisedText(change.afterText(), change.embedding())));
        requirementWriteRepository.copyRevisions(base.getId(), version.getId(), revised, (requirementId, offsets) -> {
            int[] range = patched.ranges().get(requirementId);
            return range != null ? range : new int[]{patched.mapStart(offsets[0]), patched.mapEnd(offsets[1])};
        });
        return version;
    }

    // 최신 버전에서 요구사항이 가리키는 원문 위치
    private Replacement replacement(Long versionId, Change change) {
        Optional<int[]> offsets = jdbcClient.sql("""
                        SELECT start_offset, end_offset FROM requirement_revisions
                        WHERE requirement_id = :requirementId AND document_version_id = :versionId
                          AND start_offset IS NOT NULL AND end_offset IS NOT NULL
                        """)
                .param("requirementId", change.requirementId())
                .param("versionId", versionId)
                .query((rs, rowNum) -> new int[]{rs.getInt("start_offset"), rs.getInt("end_offset")})
                .optional();
        int[] range = offsets.orElseThrow(() -> cannotLocate(change));
        return new Replacement(change.requirementId(), range[0], range[1], change.afterText());
    }

    private static BusinessException cannotLocate(Change change) {
        String label = change == null ? "요구사항" : "R-%02d".formatted(change.reqNo());
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                "%s 문장을 최신 기획서에서 찾을 수 없어 원문에 반영할 수 없습니다.".formatted(label));
    }
}
