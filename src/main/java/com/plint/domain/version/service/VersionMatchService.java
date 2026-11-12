package com.plint.domain.version.service;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.entity.DocumentVersionStatus;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.domain.task.service.TaskUpdateLauncher;
import com.plint.domain.version.dto.MatchAcceptAiResponse;
import com.plint.domain.version.dto.MatchChoiceResponse;
import com.plint.domain.version.dto.MatchCompleteResponse;
import com.plint.domain.version.dto.VersionMatchesResponse;
import com.plint.domain.version.repository.VersionMatchRepository;
import com.plint.domain.version.repository.VersionMatchRepository.Item;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 새 버전 확인 (DOC-11 · 12 · 13 · 16, 정책서 06b ~ 06e). 관리자 기획자만
 */
@Service
@RequiredArgsConstructor
public class VersionMatchService {

    private static final List<String> CHOICES = List.of("SAME_EDITED", "NEW");

    private final DocumentVersionRepository documentVersionRepository;
    private final ProjectRepository projectRepository;
    private final VersionMatchRepository versionMatchRepository;
    private final VersionMatchCompleter versionMatchCompleter;
    private final TaskUpdateLauncher taskUpdateLauncher;
    private final TeamPermission teamPermission;

    @Transactional(readOnly = true)
    public VersionMatchesResponse matches(Long userId, Long versionId, boolean needsReviewOnly) {
        DocumentVersion version = documentVersionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
        requirePlanner(userId, version);
        String from = versionMatchRepository.previousReady(version.getProjectId(), version.getMajor(), version.getMinor())
                .flatMap(documentVersionRepository::findById)
                .map(DocumentVersion::label)
                .orElse(null);
        List<VersionMatchesResponse.Item> items = versionMatchRepository.items(versionId, needsReviewOnly).stream()
                .map(item -> new VersionMatchesResponse.Item(item.matchId(), "R-%02d".formatted(item.reqNo()),
                        item.oldText(), item.newText(), item.matchType(), item.similarity(), item.needsReview(),
                        item.aiChoice(), item.finalChoice()))
                .toList();
        return new VersionMatchesResponse(from, version.label(), versionMatchRepository.remaining(versionId), items);
    }

    @Transactional
    public MatchChoiceResponse choose(Long userId, Long matchId, String finalChoice) {
        Long versionId = versionMatchRepository.versionOf(matchId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_MATCH_NOT_FOUND));
        DocumentVersion version = lockMatching(userId, versionId);
        if (finalChoice == null || !CHOICES.contains(finalChoice)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "finalChoice는 SAME_EDITED / NEW 중에서 보내 주세요.");
        }
        versionMatchRepository.choose(matchId, finalChoice);
        Long next = versionMatchRepository.items(version.getId(), true).stream()
                .filter(item -> item.finalChoice() == null)
                .map(Item::matchId)
                .findFirst()
                .orElse(null);
        return new MatchChoiceResponse(matchId, finalChoice, versionMatchRepository.remaining(versionId), next);
    }

    /**
     * 남은 확인 항목에 AI 추천을 한 번에 적용 (확인 마치기는 DOC-13을 따로 부름)
     */
    @Transactional
    public MatchAcceptAiResponse acceptAi(Long userId, Long versionId) {
        lockMatching(userId, versionId);
        int applied = versionMatchRepository.acceptAi(versionId);
        return new MatchAcceptAiResponse(applied, versionMatchRepository.remaining(versionId));
    }

    @Transactional
    public MatchCompleteResponse complete(Long userId, Long versionId) {
        DocumentVersion version = lockMatching(userId, versionId);
        VersionMatchCompleter.Completed completed = versionMatchCompleter.complete(version);
        return new MatchCompleteResponse(completed.reverifyJob().getId(), completed.reverifyJob().getKind(),
                completed.closedIssues(), taskUpdateLauncher.queue(version.getProjectId(), version.getId(), "NEW_VERSION"));
    }

    // 버전을 잠그고 확인 중(MATCHING)인지
    private DocumentVersion lockMatching(Long userId, Long versionId) {
        DocumentVersion version = documentVersionRepository.findByIdForUpdate(versionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
        requirePlanner(userId, version);
        if (version.getStatus() == DocumentVersionStatus.READY) {
            throw new BusinessException(ErrorCode.DOC_409_MATCH_LOCKED);
        }
        if (version.getStatus() != DocumentVersionStatus.MATCHING) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_ANALYZED);
        }
        return version;
    }

    private void requirePlanner(Long userId, DocumentVersion version) {
        Long teamId = projectRepository.findById(version.getProjectId())
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND)).getTeamId();
        teamPermission.requireAdminWithAnyJob(userId, teamId, Job.PLANNER);
    }
}
