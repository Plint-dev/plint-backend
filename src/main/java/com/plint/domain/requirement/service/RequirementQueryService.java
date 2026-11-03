package com.plint.domain.requirement.service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.requirement.dto.RequirementDetailResponse;
import com.plint.domain.requirement.dto.RequirementListResponse;
import com.plint.domain.requirement.dto.RequirementSearchResponse;
import com.plint.domain.requirement.repository.RequirementQueryRepository;
import com.plint.domain.requirement.repository.RequirementQueryRepository.Basic;
import com.plint.domain.requirement.repository.RequirementQueryRepository.Revision;
import com.plint.domain.requirement.repository.RequirementQueryRepository.Row;
import com.plint.domain.requirement.repository.RequirementQueryRepository.Versions;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 요구사항 표 (REQ-01) · 상세 (REQ-02). 요구사항 메뉴는 기획 직무만
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RequirementQueryService {

    private static final Set<String> FIELDS = Set.of("POLICY", "UX", "TECH");
    private static final Set<String> PRIORITIES = Set.of("MUST", "SHOULD", "COULD", "EXCLUDED");
    private static final Set<String> CHANGES = Set.of("MODIFIED", "ADDED", "DELETED");
    private static final Set<String> SORTS = Set.of("docOrder", "recentChange", "issueCount");
    private static final int MAX_SIZE = 100;
    // 검색어 "R-07" · "r7" · "R-7"은 번호로 (int 범위 안에서만)
    private static final Pattern LABEL = Pattern.compile("^r-?0*(\\d{1,9})$");

    private final RequirementQueryRepository requirementQueryRepository;
    private final TeamPermission teamPermission;

    public record Query(String q, String field, String section, List<String> priorities, List<String> changes,
                        String sort, int page, int size) {
    }

    public RequirementListResponse list(Long userId, Long projectId, Query query) {
        requirePlanner(teamPermission.requireProjectMember(userId, projectId));
        validate(query);
        List<String> tokens = query.q() == null ? List.of()
                : List.of(query.q().trim().toLowerCase(Locale.ROOT).split("\\s+")).stream().filter(t -> !t.isEmpty()).toList();
        List<String> priorities = query.priorities() == null ? List.of() : query.priorities();
        List<String> changes = query.changes() == null ? List.of() : query.changes();

        Versions versions = requirementQueryRepository.versions(projectId);
        List<Row> rows = versions.latest() == null ? List.of() : requirementQueryRepository.rows(projectId, versions);
        boolean hasPrevious = versions.previous() != null;

        List<Row> matched = rows.stream()
                // 빠진 요구사항은 "삭제"를 고를 때만
                .filter(row -> row.latestText() != null || changes.contains("DELETED"))
                .filter(row -> changes.isEmpty() || changes.contains(change(row, hasPrevious)))
                .filter(row -> query.field() == null || row.fields().contains(query.field()))
                .filter(row -> query.section() == null || query.section().equals(section(row)))
                .filter(row -> priorities.isEmpty() || priorities.contains(row.priority()))
                .filter(row -> tokens.stream().allMatch(token -> matches(row, token)))
                .sorted(comparator(query.sort()))
                .toList();

        int total = matched.size();
        // page가 아주 커도 넘치지 않게 long으로 계산
        int from = (int) Math.min((query.page() - 1L) * query.size(), total);
        List<RequirementListResponse.Item> items = matched.subList(from, Math.min(from + query.size(), total)).stream()
                .map(row -> new RequirementListResponse.Item(row.requirementId(), label(row.reqNo()), text(row),
                        row.fields(), row.priority(), row.priorityConfirmed(), row.openIssues(), row.latestText() == null))
                .toList();
        String emptyReason = null;
        if (total == 0 && !rows.isEmpty()) {
            boolean filtered = query.field() != null || query.section() != null || !priorities.isEmpty() || !changes.isEmpty();
            emptyReason = !tokens.isEmpty() ? "SEARCH" : filtered ? "FILTER" : null;
        }
        return new RequirementListResponse(items, query.page(), query.size(), total,
                (int) Math.ceil(total / (double) query.size()), emptyReason);
    }

    /**
     * 이슈를 올릴 때 관련 요구사항 찾기 (ISS-12). 직무와 상관없이 팀 멤버 누구나, 최신 버전 요구사항만 문서 순서로
     */
    public RequirementSearchResponse search(Long userId, Long projectId, String q) {
        teamPermission.requireProjectMember(userId, projectId);
        if (q == null || q.isBlank()) {
            throw invalid("검색어를 입력해 주세요.");
        }
        List<String> tokens = List.of(q.trim().toLowerCase(Locale.ROOT).split("\\s+"));
        Versions versions = requirementQueryRepository.versions(projectId);
        List<Row> rows = versions.latest() == null ? List.of() : requirementQueryRepository.rows(projectId, versions);
        List<RequirementSearchResponse.Item> items = rows.stream()
                .filter(row -> row.latestText() != null)
                .filter(row -> tokens.stream().allMatch(token -> matches(row, token)))
                .sorted(comparator("docOrder"))
                .map(row -> new RequirementSearchResponse.Item(row.requirementId(), label(row.reqNo()), row.latestText(),
                        row.latestSection()))
                .toList();
        return new RequirementSearchResponse(items.size(), items);
    }

    public RequirementDetailResponse detail(Long userId, Long requirementId) {
        Basic requirement = requirementQueryRepository.basic(requirementId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REQ_404_NOT_FOUND));
        requirePlanner(teamPermission.requireProjectMember(userId, requirement.projectId()));

        List<Revision> revisions = requirementQueryRepository.revisions(requirementId);
        if (revisions.isEmpty()) {
            throw new BusinessException(ErrorCode.REQ_404_NOT_FOUND);
        }
        Revision current = revisions.getFirst();
        // 지금 문장과 다른 가장 최근 문장
        RequirementDetailResponse.Previous previous = revisions.stream().skip(1)
                .filter(revision -> !Objects.equals(revision.text(), current.text()))
                .findFirst()
                .map(revision -> new RequirementDetailResponse.Previous(revision.version(), revision.text()))
                .orElse(null);
        RequirementDetailResponse.Decision decision = requirementQueryRepository.lastDecision(requirementId)
                .map(row -> new RequirementDetailResponse.Decision("I-%02d".formatted(row.issueNo()), row.decidedAt(),
                        row.reason()))
                .orElse(null);
        Versions versions = requirementQueryRepository.versions(requirement.projectId());
        boolean deleted = !current.versionId().equals(versions.latest());

        return new RequirementDetailResponse(requirement.requirementId(), label(requirement.reqNo()), current.text(),
                previous, decision, current.sectionTitle(), requirement.fields(), requirement.priority(),
                requirement.priorityConfirmed(), deleted, requirementQueryRepository.openIssueIds(requirementId));
    }

    private static void requirePlanner(TeamMembership membership) {
        if (!membership.hasJob(Job.PLANNER)) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "기획 직무만 볼 수 있습니다.");
        }
    }

    private static void validate(Query query) {
        if (query.field() != null && !FIELDS.contains(query.field())) {
            throw invalid("field는 POLICY / UX / TECH 중에서 보내 주세요.");
        }
        if (query.priorities() != null && !PRIORITIES.containsAll(query.priorities())) {
            throw invalid("priority는 MUST / SHOULD / COULD / EXCLUDED 중에서 보내 주세요.");
        }
        if (query.changes() != null && !CHANGES.containsAll(query.changes())) {
            throw invalid("change는 MODIFIED / ADDED / DELETED 중에서 보내 주세요.");
        }
        if (!SORTS.contains(query.sort())) {
            throw invalid("sort는 docOrder / recentChange / issueCount 중에서 보내 주세요.");
        }
        if (query.page() < 1 || query.size() < 1 || query.size() > MAX_SIZE) {
            throw invalid("page는 1 이상, size는 1 ~ " + MAX_SIZE + "로 보내 주세요.");
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }

    /**
     * 바로 앞 버전과 비교. 앞 버전이 없으면(첫 버전) 바뀐 것 없음
     */
    private static String change(Row row, boolean hasPrevious) {
        if (row.latestText() == null) {
            return "DELETED";
        }
        if (!hasPrevious) {
            return null;
        }
        if (row.previousText() == null) {
            return "ADDED";
        }
        return row.previousText().equals(row.latestText()) ? null : "MODIFIED";
    }

    // 띄어쓰기로 나눈 낱말마다 문장에 들어 있거나 R-번호가 같아야 함
    private static boolean matches(Row row, String token) {
        Matcher label = LABEL.matcher(token);
        if (label.matches() && Integer.parseInt(label.group(1)) == row.reqNo()) {
            return true;
        }
        return text(row).toLowerCase(Locale.ROOT).contains(token);
    }

    private static Comparator<Row> comparator(String sort) {
        Comparator<Row> docOrder = Comparator.comparing(Row::start, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparingInt(Row::reqNo);
        return switch (sort) {
            case "recentChange" -> Comparator.comparing(Row::changedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(docOrder);
            case "issueCount" -> Comparator.comparingInt(Row::openIssues).reversed().thenComparing(docOrder);
            default -> docOrder;
        };
    }

    private static String text(Row row) {
        return row.latestText() != null ? row.latestText() : row.previousText();
    }

    private static String section(Row row) {
        return row.latestText() != null ? row.latestSection() : row.previousSection();
    }

    private static String label(int reqNo) {
        return "R-%02d".formatted(reqNo);
    }
}
