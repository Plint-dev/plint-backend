package com.plint.domain.version.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.version.dto.VersionCompareResponse;
import com.plint.domain.version.repository.VersionHistoryRepository;
import com.plint.domain.version.repository.VersionHistoryRepository.Change;
import com.plint.domain.version.repository.VersionHistoryRepository.Version;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 버전 비교 (DOC-14). 기획 직무만 (버전 목록과 같게)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class VersionHistoryService {

    static final int ROWS_PER_STEP = 5;
    private static final Set<String> KINDS = Set.of("ALL", "MODIFIED", "ADDED", "DELETED", "NEW_ISSUE");

    private final VersionHistoryRepository versionHistoryRepository;
    private final TeamPermission teamPermission;

    /**
     * 앞 버전 다음부터 뒤 버전까지 분석이 끝난 버전마다 바로 앞(분석이 끝난) 버전과 비교
     *
     * @param kind ALL(기본) / MODIFIED / ADDED / DELETED / NEW_ISSUE
     */
    public VersionCompareResponse compare(Long userId, Long projectId, Long fromId, Long toId, String kind) {
        requirePlanner(userId, projectId);
        String filter = kind == null ? "ALL" : kind;
        if (!KINDS.contains(filter)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "kind는 ALL / MODIFIED / ADDED / DELETED / NEW_ISSUE 중에서 보내 주세요.");
        }
        if (fromId == null || toId == null) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "from과 to를 보내 주세요.");
        }
        List<Version> versions = versionHistoryRepository.versions(projectId);
        Map<Long, Version> byId = versions.stream().collect(Collectors.toMap(Version::versionId, Function.identity()));
        Version from = byId.get(fromId);
        Version to = byId.get(toId);
        if (from == null || to == null) {
            throw new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND);
        }
        if (versions.indexOf(to) <= versions.indexOf(from)) {
            throw new BusinessException(ErrorCode.DOC_400_INVALID_RANGE);
        }
        if (!from.ready() || !to.ready()) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_ANALYZED);
        }

        List<Version> range = versions.subList(versions.indexOf(from), versions.indexOf(to) + 1).stream()
                .filter(Version::ready)
                .toList();
        List<VersionCompareResponse.Step> steps = new ArrayList<>();
        for (int i = 1; i < range.size(); i++) {
            steps.add(step(projectId, range.get(i - 1), range.get(i), filter));
        }
        List<VersionCompareResponse.NewIssue> newIssues = List.of();
        if ("ALL".equals(filter) || "NEW_ISSUE".equals(filter)) {
            newIssues = versionHistoryRepository.issuesDetectedIn(range.subList(1, range.size()).stream()
                            .map(Version::versionId).toList()).stream()
                    .map(issue -> new VersionCompareResponse.NewIssue(issue.issueId(), issueLabel(issue.issueNo()),
                            issue.title(), issue.severity(), byId.get(issue.versionId()).label()))
                    .toList();
        }
        return new VersionCompareResponse(new VersionCompareResponse.Range(from.versionId(), from.label()),
                new VersionCompareResponse.Range(to.versionId(), to.label()), steps, newIssues);
    }

    private VersionCompareResponse.Step step(Long projectId, Version previous, Version version, String filter) {
        List<VersionCompareResponse.Row> all = versionHistoryRepository
                .changes(projectId, previous.versionId(), version.versionId()).stream()
                .map(VersionHistoryService::row)
                .toList();
        VersionCompareResponse.Counts counts = new VersionCompareResponse.Counts(count(all, "MODIFIED"),
                count(all, "ADDED"), count(all, "DELETED"));
        List<VersionCompareResponse.Row> rows = switch (filter) {
            case "ALL" -> all;
            case "NEW_ISSUE" -> List.of();
            default -> all.stream().filter(row -> row.type().equals(filter)).toList();
        };
        return new VersionCompareResponse.Step(version.versionId(), version.label(),
                version.createdAt().atZoneSameInstant(KstTime.ZONE).toLocalDate(), version.source(), counts,
                rows.stream().limit(ROWS_PER_STEP).toList(), Math.max(0, rows.size() - ROWS_PER_STEP));
    }

    private static VersionCompareResponse.Row row(Change change) {
        String type = change.before() == null ? "ADDED" : change.after() == null ? "DELETED" : "MODIFIED";
        return new VersionCompareResponse.Row(type, change.requirementId(), "R-%02d".formatted(change.reqNo()),
                change.section(), change.before(), change.after(),
                change.issueNo() == null ? null : issueLabel(change.issueNo()));
    }

    private static int count(List<VersionCompareResponse.Row> rows, String type) {
        return (int) rows.stream().filter(row -> row.type().equals(type)).count();
    }

    private TeamMembership requirePlanner(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        if (!membership.hasJob(Job.PLANNER)) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "기획 직무만 볼 수 있습니다.");
        }
        return membership;
    }

    static String issueLabel(int issueNo) {
        return "I-%02d".formatted(issueNo);
    }
}
