package com.plint.domain.version.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.domain.version.repository.VersionMatchRepository;
import com.plint.domain.version.repository.VersionMatchRepository.Item;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 새 버전 확인 마무리 (DOC-13, 확인할 짝이 없으면 분석 직후 자동으로).
 * - 사람이 AI와 다르게 고른 짝은 문장을 고른 요구사항 아래로 옮김
 * - NEW(새로 생긴 문장)로 정해진 옛 요구사항과 새 버전에서 빠진 요구사항은 삭제 표시, NEW 쪽 열린 이슈는 REQ_REPLACED, 빠진 쪽 열린 이슈는 REQ_DELETED로 닫음
 * - 버전을 READY로, 재검사(REVERIFY) 작업 시작
 */
@Component
@RequiredArgsConstructor
public class VersionMatchCompleter {

    private final VersionMatchRepository versionMatchRepository;
    private final ProjectRepository projectRepository;
    private final ReverifyLauncher reverifyLauncher;

    /**
     * @param reverifyJob 재검사 작업
     * @param closedIssues REQ_REPLACED · REQ_DELETED로 닫은 이슈 수
     */
    public record Completed(AiJob reverifyJob, int closedIssues) {
    }

    /**
     * 버전을 잠근 호출하는 쪽 트랜잭션 안에서
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Completed complete(DocumentVersion version) {
        Long versionId = version.getId();
        projectRepository.findByIdForUpdate(version.getProjectId()).orElseThrow();
        List<Item> reviews = versionMatchRepository.items(versionId, true);
        if (reviews.stream().anyMatch(item -> item.finalChoice() == null)) {
            throw new BusinessException(ErrorCode.DOC_409_VERSION_CHECK_REMAINING, "확인하지 않은 항목이 남아 있습니다.");
        }

        Set<Long> replaced = new LinkedHashSet<>(versionMatchRepository.autoReplacedRequirements(versionId));
        for (Item item : reviews) {
            String choice = item.finalChoice();
            if ("SAME_EDITED".equals(choice) && "NEW".equals(item.aiChoice())) {
                versionMatchRepository.moveRevision(item.newRevisionId(), item.oldRequirementId());
                versionMatchRepository.deleteRequirement(item.newRequirementId());
            } else if ("NEW".equals(choice) && "SAME_EDITED".equals(item.aiChoice())) {
                VersionMatchRepository.RequirementInfo info = versionMatchRepository.requirementInfo(item.oldRequirementId());
                Long created = versionMatchRepository.newRequirement(version.getProjectId(), info.fields(), info.priority());
                versionMatchRepository.moveRevision(item.newRevisionId(), created);
            }
            if ("NEW".equals(choice)) {
                replaced.add(item.oldRequirementId());
            }
        }

        List<Long> removed = versionMatchRepository.deletedRequirements(versionId);
        List<Long> deleted = new ArrayList<>(removed);
        deleted.addAll(replaced);
        versionMatchRepository.markDeleted(deleted.stream().distinct().toList(), versionId);
        int closed = versionMatchRepository.closeReplacedIssues(List.copyOf(replaced))
                + versionMatchRepository.closeDeletedIssues(removed);
        version.finishAnalyzing();
        return new Completed(reverifyLauncher.queue(version.getProjectId(), versionId), closed);
    }
}
