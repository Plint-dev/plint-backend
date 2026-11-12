package com.plint.domain.version.service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.version.dto.VersionCompareResponse;
import com.plint.domain.version.dto.VersionTimelineResponse;
import com.plint.domain.version.repository.VersionHistoryRepository;
import com.plint.domain.version.repository.VersionHistoryRepository.AppliedDecision;
import com.plint.domain.version.repository.VersionHistoryRepository.Change;
import com.plint.domain.version.repository.VersionHistoryRepository.DecisionChange;
import com.plint.domain.version.repository.VersionHistoryRepository.IssueSpan;
import com.plint.domain.version.repository.VersionHistoryRepository.Version;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 버전 비교 (DOC-14) · 버전 타임라인 (DOC-15). 기획 직무만 (버전 목록과 같게)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class VersionHistoryService {

    static final int ROWS_PER_STEP = 5;
    private static final int MAX_SIZE = 100;
    private static final Set<String> KINDS = Set.of("ALL", "MODIFIED", "ADDED", "DELETED", "NEW_ISSUE");

    private final VersionHistoryRepository versionHistoryRepository;
    private final TeamPermission teamPermission;

    /**
     * 앞 버전 다음부터 뒤 버전까지 분석이 끝난 버전마다 바로 앞(분석이 끝난) 버전과 비교
     *
     * @param kind ALL(기본) / MODIFIED / ADDED / DELETED / NEW_ISSUE
     * @param all  true면 단계마다 줄 수를 자르지 않음 (화면의 'N개 더 보기'용)
     */
    public VersionCompareResponse compare(Long userId, Long projectId, Long fromId, Long toId, String kind,
                                          boolean all) {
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
            steps.add(step(projectId, range.get(i - 1), range.get(i), filter, all ? Integer.MAX_VALUE : ROWS_PER_STEP));
        }
        List<VersionCompareResponse.NewIssue> newIssues = List.of();
        if ("ALL".equals(filter) || "NEW_ISSUE".equals(filter)) {
            newIssues = versionHistoryRepository.issuesDetectedIn(range.subList(1, range.size()).stream()
                            .map(Version::versionId).toList()).stream()
                    .map(issue -> new VersionCompareResponse.NewIssue(issue.issueId(), issueLabel(issue.issueNo()),
                            issue.title(), issue.detectType(), issue.severity(), byId.get(issue.versionId()).label()))
                    .toList();
        }
        return new VersionCompareResponse(new VersionCompareResponse.Range(from.versionId(), from.label()),
                new VersionCompareResponse.Range(to.versionId(), to.label()), steps, newIssues);
    }

    /**
     * 분석이 끝난 버전 흐름과, 반영된 결정이 버전마다 어떤 상태인지 (저장하지 않고 버전 문장으로 계산)
     */
    public VersionTimelineResponse timeline(Long userId, Long projectId, int page, int size) {
        requirePlanner(userId, projectId);
        if (page < 1) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "page는 1부터 보내 주세요.");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "size는 1~" + MAX_SIZE + " 사이로 보내 주세요.");
        }
        List<Version> versions = versionHistoryRepository.versions(projectId).stream().filter(Version::ready).toList();
        Map<Long, Integer> requirementCounts = versionHistoryRepository.requirementCounts(projectId);
        List<IssueSpan> issues = versionHistoryRepository.issueSpans(projectId);
        List<VersionTimelineResponse.Version> versionViews = new ArrayList<>();
        for (int i = 0; i < versions.size(); i++) {
            Version version = versions.get(i);
            OffsetDateTime end = i + 1 < versions.size() ? versions.get(i + 1).createdAt() : null;
            versionViews.add(new VersionTimelineResponse.Version(version.versionId(), version.label(),
                    version.createdAt().atZoneSameInstant(KstTime.ZONE).toLocalDate(), version.source(),
                    requirementCounts.getOrDefault(version.versionId(), 0), openAt(issues, end)));
        }

        long total = versionHistoryRepository.countAppliedDecisions(projectId);
        List<AppliedDecision> decisions = versionHistoryRepository.appliedDecisions(projectId, (page - 1) * size, size);
        Map<Long, List<DecisionChange>> changes = versionHistoryRepository
                .decisionChanges(decisions.stream().map(AppliedDecision::decisionId).toList()).stream()
                .collect(Collectors.groupingBy(DecisionChange::decisionId));
        Map<Long, Map<Long, String>> texts = versionHistoryRepository.texts(changes.values().stream()
                .flatMap(List::stream).map(DecisionChange::requirementId).distinct().toList());
        Map<Long, Integer> order = new LinkedHashMap<>();
        versions.forEach(version -> order.put(version.versionId(), order.size()));
        Map<Long, String> labels = versionHistoryRepository.versions(projectId).stream()
                .collect(Collectors.toMap(Version::versionId, Version::label));

        List<VersionTimelineResponse.Decision> items = decisions.stream()
                .map(decision -> new VersionTimelineResponse.Decision(decision.issueId(),
                        issueLabel(decision.issueNo()), decision.title(),
                        decision.decidedAt().atZoneSameInstant(KstTime.ZONE).toLocalDate(),
                        labels.get(decision.appliedVersionId()),
                        states(versions, order, decision, changes.getOrDefault(decision.decisionId(), List.of()),
                                texts)))
                .toList();
        int totalPages = (int) ((total + size - 1) / size);
        return new VersionTimelineResponse(versionViews, new VersionTimelineResponse.Decisions(items, page, size,
                total, totalPages, page < totalPages));
    }

    // 반영 전 null, 반영한 버전 APPLIED, 이후 버전은 결정 문장과 비교
    private static Map<String, String> states(List<Version> versions, Map<Long, Integer> order,
                                              AppliedDecision decision, List<DecisionChange> changes,
                                              Map<Long, Map<Long, String>> texts) {
        Integer applied = order.get(decision.appliedVersionId());
        Map<String, String> states = new LinkedHashMap<>();
        for (Version version : versions) {
            int index = order.get(version.versionId());
            String state = null;
            if (applied != null && index == applied) {
                state = "APPLIED";
            } else if (applied != null && index > applied) {
                state = "KEPT";
                for (DecisionChange change : changes) {
                    String text = texts.getOrDefault(change.requirementId(), Map.of()).get(version.versionId());
                    if (text == null && change.afterText() != null) {
                        state = "INVALID";
                        break;
                    }
                    if (!Objects.equals(text, change.afterText())) {
                        state = "RECHECK";
                    }
                }
            }
            states.put(version.label(), state);
        }
        return states;
    }

    // 이 버전이 최신이던 동안(다음 버전이 생길 때까지, 최신 버전은 지금) 끝까지 열려 있던 이슈 수
    private static int openAt(List<IssueSpan> issues, OffsetDateTime end) {
        return (int) issues.stream()
                .filter(issue -> end == null ? issue.closedAt() == null
                        : !issue.createdAt().isAfter(end) && (issue.closedAt() == null || issue.closedAt().isAfter(end)))
                .count();
    }

    private VersionCompareResponse.Step step(Long projectId, Version previous, Version version, String filter,
                                             int limit) {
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
                rows.stream().limit(limit).toList(), Math.max(0, rows.size() - limit));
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
