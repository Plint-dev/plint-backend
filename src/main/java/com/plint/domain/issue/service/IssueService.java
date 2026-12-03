package com.plint.domain.issue.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.issue.dto.IssueCreateRequest;
import com.plint.domain.issue.dto.IssueCreateResponse;
import com.plint.domain.issue.dto.IssueDetailResponse;
import com.plint.domain.issue.dto.IssueListResponse;
import com.plint.domain.issue.dto.IssuePerson;
import com.plint.domain.issue.dto.IssueUpdateRequest;
import com.plint.domain.issue.dto.IssueUpdateResponse;
import com.plint.domain.issue.entity.IssueType;
import com.plint.domain.issue.repository.IssueQueryRepository;
import com.plint.domain.issue.repository.IssueQueryRepository.Detail;
import com.plint.domain.issue.repository.IssueQueryRepository.Opinion;
import com.plint.domain.issue.repository.IssueQueryRepository.Row;
import com.plint.domain.issue.repository.IssueWriteRepository;
import com.plint.domain.issue.repository.IssueWriteRepository.NewIssue;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 이슈 목록 (ISS-01) · 올리기 (ISS-02) · 상세 (ISS-03) · 담당자 · 기한 · 타입 변경 (ISS-04)
 */
@Service
@RequiredArgsConstructor
public class IssueService {

    private static final Set<String> OPEN = Set.of("DISCUSSION", "REQUESTING", "HELD");
    private static final List<String> TABS = List.of("PENDING", "DECIDED", "REQUESTING", "MINE", "REQUESTED_TO_ME", "ALL");
    private static final Set<String> SOURCES = Set.of("AI", "FEEDBACK", "MANUAL");
    private static final List<String> ISSUE_TYPES = List.of("PLANNING", "POLICY", "DESIGN", "DEV", "QA");
    private static final List<String> DETECT_TYPES = List.of("CONTRADICTION", "NUMERIC", "PRIORITY", "AMBIGUOUS",
            "MISSING", "INFEASIBLE", "TEAM_RULE", "LEGAL");
    private static final List<String> SEVERITIES = List.of("HIGH", "MEDIUM", "LOW");
    private static final List<String> STATUSES = List.of("DISCUSSION", "REQUESTING", "HELD", "APPROVED", "REJECTED",
            "APPLIED", "CLOSED");
    private static final String ASSIGNEE_ME = "me";
    private static final String ASSIGNEE_NONE = "none";
    private static final int TITLE_LIMIT = 200;
    private static final int MAX_REQUIREMENTS = 5;
    private static final int MAX_SIZE = 100;
    private static final Pattern REQ_LABEL = Pattern.compile("^r-?0*(\\d{1,9})$");
    private static final Pattern ISSUE_LABEL = Pattern.compile("^i-?0*(\\d{1,9})$");

    private final IssueQueryRepository issueQueryRepository;
    private final IssueWriteRepository issueWriteRepository;
    private final TeamPermission teamPermission;
    private final NotificationRepository notificationRepository;
    private final JdbcClient jdbcClient;

    /**
     * 필터 칸마다 여러 값 (같은 칸 안은 OR, 칸끼리 AND). 빈 목록이면 거르지 않음
     *
     * @param assignees 담당자 userId · "me"(나) · "none"(담당자 없음)
     */
    public record ListQuery(String tab, String source, String q, Long requirementId, List<String> issueTypes,
                            List<String> detectTypes, List<String> severities, List<String> statuses,
                            List<String> assignees, int page, int size) {
    }

    /**
     * 프로젝트 팀 멤버 누구나. 결정 기한이 가까운 순 (기한 없는 이슈는 뒤, 같으면 최근 이슈 먼저)
     */
    @Transactional(readOnly = true)
    public IssueListResponse list(Long userId, Long projectId, ListQuery query) {
        teamPermission.requireProjectMember(userId, projectId);
        if (!TABS.contains(query.tab())) {
            throw invalid("tab은 PENDING / REQUESTING / MINE / REQUESTED_TO_ME / ALL 중에서 보내 주세요.");
        }
        if (query.source() != null && !SOURCES.contains(query.source())) {
            throw invalid("source는 AI / FEEDBACK / MANUAL 중에서 보내 주세요.");
        }
        if (query.page() < 1 || query.size() < 1 || query.size() > MAX_SIZE) {
            throw invalid("page는 1 이상, size는 1 ~ " + MAX_SIZE + "로 보내 주세요.");
        }
        Set<String> issueTypes = values("issueType", query.issueTypes(), ISSUE_TYPES);
        Set<String> detectTypes = values("detectType", query.detectTypes(), DETECT_TYPES);
        Set<String> severities = values("severity", query.severities(), SEVERITIES);
        Set<String> statuses = values("status", query.statuses(), STATUSES);
        Predicate<Row> assignee = assignee(query.assignees(), userId);
        List<String> tokens = query.q() == null ? List.of()
                : List.of(query.q().trim().toLowerCase(Locale.ROOT).split("\\s+")).stream().filter(t -> !t.isEmpty()).toList();

        List<Row> filtered = issueQueryRepository.rows(projectId, userId).stream()
                .filter(row -> query.source() == null || query.source().equals(row.source()))
                .filter(row -> query.requirementId() == null || row.requirementIds().contains(query.requirementId()))
                .filter(row -> tokens.stream().allMatch(token -> matches(row, token)))
                .filter(row -> issueTypes.isEmpty() || issueTypes.contains(row.issueType()))
                .filter(row -> detectTypes.isEmpty() || detectTypes.contains(row.detectType()))
                .filter(row -> severities.isEmpty() || severities.contains(row.severity()))
                .filter(row -> statuses.isEmpty() || statuses.contains(row.status()))
                .filter(assignee)
                .toList();
        Map<String, Integer> tabs = new LinkedHashMap<>();
        for (String tab : TABS) {
            tabs.put(tab, (int) filtered.stream().filter(tab(tab, userId)).count());
        }
        List<Row> rows = filtered.stream()
                .filter(tab(query.tab(), userId))
                .sorted(Comparator.comparing(Row::deadline, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Comparator.comparingInt(Row::issueNo).reversed()))
                .toList();

        int total = rows.size();
        int from = (int) Math.min((query.page() - 1L) * query.size(), total);
        LocalDate today = LocalDate.now(KstTime.ZONE);
        List<IssueListResponse.Item> items = rows.subList(from, Math.min(from + query.size(), total)).stream()
                .map(row -> new IssueListResponse.Item(row.issueId(), label(row.issueNo()), row.title(), row.issueType(),
                        row.detectType(), row.severity(), row.status(), IssuePerson.of(row.assigneeId(), row.assigneeName()),
                        requester(row), row.deadline(),
                        row.deadline() == null ? null : (int) ChronoUnit.DAYS.between(today, row.deadline())))
                .toList();
        return new IssueListResponse(tabs, items, query.page(), query.size(), total,
                (int) Math.ceil(total / (double) query.size()));
    }

    /**
     * 프로젝트 팀 멤버 누구나. 담당자를 비우면 기본 담당자 규칙으로 정하고, 담당자에게 알림
     */
    @Transactional
    public IssueCreateResponse create(Long userId, Long projectId, IssueCreateRequest request) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        String title = request.title() == null ? "" : request.title().trim();
        if (title.isEmpty()) {
            throw invalid("제목을 입력해 주세요.");
        }
        if (title.length() > TITLE_LIMIT) {
            throw invalid("제목은 " + TITLE_LIMIT + "자까지 쓸 수 있어요.");
        }
        IssueType type = issueType(request.issueType(), true);
        validateDeadline(request.deadline());
        if (request.feedbackId() != null && jdbcClient
                .sql("SELECT 1 FROM feedbacks WHERE feedback_id = :id AND project_id = :projectId")
                .param("id", request.feedbackId())
                .param("projectId", projectId)
                .query(Integer.class).list().isEmpty()) {
            throw invalid("이 프로젝트의 피드백이 아닙니다.");
        }
        Long latestVersionId = latestVersionId(projectId);
        IssueWriteRepository.Quote quote = quote(request.quote(), latestVersionId);
        List<Long> requirementIds = requirementIds(projectId, request.requirementIds(),
                quote == null ? List.of() : quotedRequirementIds(latestVersionId, quote));

        issueWriteRepository.lockProject(projectId);
        Optional<Integer> openIssue = issueQueryRepository.openIssueOn(requirementIds);
        if (openIssue.isPresent()) {
            throw new BusinessException(ErrorCode.ISSUE_409_OPEN_ISSUE_EXISTS,
                    "이미 해당 요구사항에 진행 중인 이슈(%s)가 있습니다.".formatted(label(openIssue.get())));
        }
        Long assigneeId = request.assigneeId();
        if (assigneeId != null) {
            requireActiveMember(membership.teamId(), assigneeId);
        } else {
            assigneeId = AssigneeRule.choose(type, !requirementIds.isEmpty(), issueWriteRepository.members(projectId));
        }

        String description = request.description() == null || request.description().isBlank() ? null : request.description().trim();
        Long issueId = issueWriteRepository.insert(new NewIssue(projectId, title, description, null,
                request.feedbackId() != null ? "FEEDBACK" : "MANUAL", type, null, null, assigneeId, latestVersionId,
                requirementIds, userId, request.deadline(), request.feedbackId(), quote));
        Detail issue = issueQueryRepository.detail(issueId).orElseThrow();
        notifyAssigned(issue, assigneeId, userId);
        return new IssueCreateResponse(issueId, label(issue.issueNo()), issue.status(),
                IssuePerson.of(issue.assigneeId(), issue.assigneeName()));
    }

    /**
     * 프로젝트 팀 멤버 누구나
     */
    @Transactional(readOnly = true)
    public IssueDetailResponse detail(Long userId, Long issueId) {
        Detail issue = issue(issueId);
        TeamMembership membership = teamPermission.requireMember(userId, issue.teamId());
        boolean open = OPEN.contains(issue.status());

        List<IssueDetailResponse.Requirement> requirements = issueQueryRepository.requirements(issueId).stream()
                .map(r -> new IssueDetailResponse.Requirement(r.requirementId(), "R-%02d".formatted(r.reqNo()), r.text()))
                .toList();
        List<Opinion> opinions = issueQueryRepository.opinions(issueId, issue.teamId());
        List<IssueDetailResponse.OpinionItem> answered = opinions.stream()
                .filter(opinion -> opinion.answeredAt() != null)
                .map(opinion -> new IssueDetailResponse.OpinionItem(opinion.opinionId(),
                        opinion.opinionRequestId(), opinion.name(), opinion.jobs(),
                        opinion.body(), KstTime.toOffset(opinion.answeredAt()),
                        KstTime.toOffset(opinion.editedAt()),
                        open && opinion.userId().equals(userId)))
                .toList();
        // 같은 사람에게 여러 번 요청했으면 가장 최근 요청
        IssueDetailResponse.MyRequest myRequest = opinions.stream()
                .filter(opinion -> opinion.userId().equals(userId))
                .max(Comparator.comparing(Opinion::opinionRequestId))
                .map(opinion -> new IssueDetailResponse.MyRequest(opinion.opinionRequestId(), opinion.requestedByName(),
                        opinion.requestContent(), opinion.requestDeadline(), opinion.answeredAt() != null))
                .orElse(null);
        // 요청 한 건에 받은 사람 여럿. 쿼리는 받은 사람마다 한 줄이라 요청 번호로 묶음 (보낸 순)
        List<IssueDetailResponse.OpinionRequest> requests = opinions.stream()
                .collect(Collectors.groupingBy(Opinion::opinionRequestId, TreeMap::new, Collectors.toList()))
                .values().stream()
                .map(rows -> {
                    Opinion first = rows.getFirst();
                    return new IssueDetailResponse.OpinionRequest(first.opinionRequestId(), first.requestedByName(),
                            first.requestContent(), first.requestDeadline(), KstTime.toOffset(first.requestedAt()),
                            rows.stream()
                                    .sorted(Comparator.comparing(Opinion::opinionId))
                                    .map(row -> new IssueDetailResponse.Recipient(row.userId(), row.name(), row.jobs(),
                                            row.answeredAt() != null))
                                    .toList());
                })
                .toList();
        IssueDetailResponse.Decision decision = issueQueryRepository.decision(issueId)
                .map(d -> new IssueDetailResponse.Decision(d.result(), d.reason(), KstTime.toOffset(d.decidedAt()),
                        d.decidedByName(), d.appliedVersion(),
                        d.optionLabel() == null ? null
                                : new IssueDetailResponse.DecisionOption(d.optionLabel(), d.optionTitle()),
                        issueQueryRepository.decisionChanges(d.decisionId()).stream()
                                .map(c -> new IssueDetailResponse.DecisionChange("R-%02d".formatted(c.reqNo()),
                                        c.beforeText(), c.afterText()))
                                .toList()))
                .orElse(null);
        IssueDetailResponse.Quote quote = issue.quoteStart() == null ? null
                : new IssueDetailResponse.Quote(issue.detectedVersionId(), issue.quoteStart(), issue.quoteEnd(),
                        issue.quoteText(), issue.quoteProposedText());

        boolean canDecide = open && membership.isAdmin() && (requirements.isEmpty() || membership.hasJob(Job.PLANNER));
        boolean canWriteOpinion = open && myRequest != null && !myRequest.answered();
        return new IssueDetailResponse(issue.issueId(), label(issue.issueNo()), issue.title(), issue.detectType(),
                issue.severity(), issue.issueType(), issue.status(), issue.closeReason(), issue.summary(), issue.description(), requirements,
                new IssueDetailResponse.Opinions(answered.size(), opinions.size(), answered, requests),
                IssuePerson.of(issue.assigneeId(), issue.assigneeName()),
                IssuePerson.of(issue.requesterId(), issue.requesterName()), issue.source(), issue.deadline(), quote,
                open ? issueQueryRepository.blockedTasks(issueId) : List.of(), myRequest, decision,
                new IssueDetailResponse.Permissions(canDecide, open && membership.isAdmin(), canWriteOpinion));
    }

    /**
     * 관리자만, 결정 전 이슈만. 보낸 칸만 바뀌고 담당자가 바뀌면 새 담당자에게 알림
     */
    @Transactional
    public IssueUpdateResponse update(Long userId, Long issueId, IssueUpdateRequest request) {
        Detail issue = issue(issueId);
        teamPermission.requireAdmin(userId, issue.teamId());
        if (request == null || (request.assigneeId() == null && request.deadline() == null && request.issueType() == null)) {
            throw invalid("바꿀 담당자 · 기한 · 타입 중 하나 이상 보내 주세요.");
        }
        if (!OPEN.contains(issue.status())) {
            throw new BusinessException(ErrorCode.ISSUE_409_ALREADY_DECIDED);
        }
        if (request.assigneeId() != null) {
            requireActiveMember(issue.teamId(), request.assigneeId());
        }
        validateDeadline(request.deadline());
        IssueType type = issueType(request.issueType(), false);

        jdbcClient.sql("""
                        UPDATE issues SET assignee_id = COALESCE(:assigneeId, assignee_id),
                                          deadline = COALESCE(:deadline, deadline),
                                          issue_type = COALESCE(:type, issue_type), updated_at = now()
                        WHERE issue_id = :issueId
                        """)
                .param("assigneeId", request.assigneeId())
                .param("deadline", request.deadline())
                .param("type", type == null ? null : type.name())
                .param("issueId", issueId)
                .update();
        Detail updated = issueQueryRepository.detail(issueId).orElseThrow();
        if (request.assigneeId() != null && !request.assigneeId().equals(issue.assigneeId())) {
            notifyAssigned(updated, request.assigneeId(), userId);
        }
        return new IssueUpdateResponse(issueId, IssuePerson.of(updated.assigneeId(), updated.assigneeName()),
                updated.deadline(), updated.issueType());
    }

    private Detail issue(Long issueId) {
        return issueQueryRepository.detail(issueId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ISSUE_404_NOT_FOUND));
    }

    // 쉼표로 이어 보낸 값도 나눔. 대소문자 무시, 모르는 값이면 400
    private static Set<String> values(String name, List<String> raw, List<String> allowed) {
        Set<String> values = new LinkedHashSet<>();
        for (String value : split(raw)) {
            String upper = value.toUpperCase(Locale.ROOT);
            if (!allowed.contains(upper)) {
                throw invalid(name + "는 " + String.join(" / ", allowed) + " 중에서 보내 주세요.");
            }
            values.add(upper);
        }
        return values;
    }

    // 담당자: userId · me · none 중 하나라도 맞으면 통과
    private static Predicate<Row> assignee(List<String> raw, Long userId) {
        List<String> values = split(raw);
        if (values.isEmpty()) {
            return row -> true;
        }
        boolean none = false;
        Set<Long> ids = new LinkedHashSet<>();
        for (String value : values) {
            String lower = value.toLowerCase(Locale.ROOT);
            if (lower.equals(ASSIGNEE_NONE)) {
                none = true;
            } else if (lower.equals(ASSIGNEE_ME)) {
                ids.add(userId);
            } else if (value.matches("\\d{1,18}")) {
                ids.add(Long.parseLong(value));
            } else {
                throw invalid("assignee는 담당자 userId · me · none 중에서 보내 주세요.");
            }
        }
        boolean includeNone = none;
        return row -> row.assigneeId() == null ? includeNone : ids.contains(row.assigneeId());
    }

    private static List<String> split(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        return raw.stream().filter(v -> v != null)
                .flatMap(v -> List.of(v.split(",")).stream())
                .map(String::trim).filter(v -> !v.isEmpty()).toList();
    }

    private static Predicate<Row> tab(String tab, Long userId) {
        return switch (tab) {
            case "PENDING" -> row -> OPEN.contains(row.status());
            // 결정 완료: 승인 · 반려 · 반영 · 종료 (보류는 다시 결정해야 해서 결정 대기)
            case "DECIDED" -> row -> !OPEN.contains(row.status());
            case "REQUESTING" -> row -> "REQUESTING".equals(row.status());
            case "MINE" -> row -> userId.equals(row.requesterId());
            case "REQUESTED_TO_ME" -> Row::requestedToMe;
            default -> row -> true;
        };
    }

    // 낱말마다 제목에 들어 있거나, 이슈 I-번호 또는 걸린 요구사항 R-번호가 같아야 함
    private static boolean matches(Row row, String token) {
        Matcher issueLabel = ISSUE_LABEL.matcher(token);
        if (issueLabel.matches() && row.issueNo() == Integer.parseInt(issueLabel.group(1))) {
            return true;
        }
        Matcher label = REQ_LABEL.matcher(token);
        if (label.matches() && row.reqNos().contains(Integer.parseInt(label.group(1)))) {
            return true;
        }
        return row.title().toLowerCase(Locale.ROOT).contains(token);
    }

    private static IssueListResponse.Requester requester(Row row) {
        if ("AI".equals(row.source())) {
            return new IssueListResponse.Requester("AI", null);
        }
        if ("FEEDBACK".equals(row.source())) {
            return new IssueListResponse.Requester("FEEDBACK", null);
        }
        return new IssueListResponse.Requester("MEMBER", row.requesterName());
    }

    private static IssueType issueType(String value, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) {
                throw invalid("이슈 타입을 골라 주세요.");
            }
            return null;
        }
        try {
            return IssueType.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw invalid("issueType은 PLANNING / POLICY / DESIGN / DEV / QA 중에서 보내 주세요.");
        }
    }

    /**
     * 고른 요구사항 + 고른 문장(quote)과 겹치는 요구사항. 중복을 빼고 합친 뒤 최대 개수 검사
     */
    private List<Long> requirementIds(Long projectId, List<Long> ids, List<Long> quotedIds) {
        LinkedHashSet<Long> merged = new LinkedHashSet<>();
        if (ids != null && !ids.isEmpty()) {
            if (ids.contains(null)) {
                throw invalid("요구사항 id가 비어 있습니다.");
            }
            List<Long> distinct = List.copyOf(new LinkedHashSet<>(ids));
            if (distinct.size() > MAX_REQUIREMENTS) {
                throw tooManyRequirements();
            }
            int found = jdbcClient.sql("SELECT COUNT(*) FROM requirements WHERE project_id = :projectId AND requirement_id IN (:ids)")
                    .param("projectId", projectId)
                    .param("ids", distinct)
                    .query(Integer.class)
                    .single();
            if (found != distinct.size()) {
                throw invalid("이 프로젝트의 요구사항이 아닙니다.");
            }
            merged.addAll(distinct);
        }
        merged.addAll(quotedIds);
        if (merged.size() > MAX_REQUIREMENTS) {
            throw tooManyRequirements();
        }
        return List.copyOf(merged);
    }

    // 최신 버전에서 고른 문장 위치와 한 글자라도 겹치는 요구사항 (문서 순서)
    private List<Long> quotedRequirementIds(Long versionId, IssueWriteRepository.Quote quote) {
        return jdbcClient.sql("""
                        SELECT rr.requirement_id FROM requirement_revisions rr
                        JOIN requirements r ON r.requirement_id = rr.requirement_id
                        WHERE rr.document_version_id = :versionId AND r.deleted_in_version_id IS NULL
                          AND rr.start_offset < :end AND rr.end_offset > :start
                        ORDER BY rr.start_offset, r.req_no
                        """)
                .param("versionId", versionId)
                .param("start", quote.start())
                .param("end", quote.end())
                .query(Long.class)
                .list();
    }

    private static BusinessException tooManyRequirements() {
        return invalid("한 이슈에 관련된 요구사항은 최대 " + MAX_REQUIREMENTS + "개까지 지정할 수 있습니다.");
    }

    private static void validateDeadline(LocalDate deadline) {
        if (deadline != null && deadline.isBefore(LocalDate.now(KstTime.ZONE))) {
            throw invalid("결정 기한은 오늘 이후로 정해 주세요.");
        }
    }

    // 최신 버전의 문장만 고를 수 있음
    private static IssueWriteRepository.Quote quote(IssueCreateRequest.Quote quote, Long latestVersionId) {
        if (quote == null) {
            return null;
        }
        if (quote.versionId() == null || quote.start() == null || quote.end() == null || quote.start() < 0
                || quote.end() <= quote.start() || quote.text() == null || quote.text().isBlank()) {
            throw invalid("고른 문장의 버전 · 위치 · 문장을 보내 주세요.");
        }
        if (!quote.versionId().equals(latestVersionId)) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_LATEST_VERSION, "최신 버전의 문장만 고를 수 있습니다.");
        }
        String proposed = quote.proposedText() == null || quote.proposedText().isBlank() ? null : quote.proposedText().trim();
        return new IssueWriteRepository.Quote(quote.start(), quote.end(), quote.text(), proposed);
    }

    // 분석이 끝난 최신 버전 (새 버전을 올려 확인하는 중이면 그 앞 버전)
    private Long latestVersionId(Long projectId) {
        return jdbcClient.sql("""
                        SELECT document_version_id FROM document_versions WHERE project_id = :projectId AND status = 'READY'
                        ORDER BY major DESC, minor DESC LIMIT 1
                        """)
                .param("projectId", projectId)
                .query(Long.class)
                .list().stream().findFirst().orElse(null);
    }

    private void requireActiveMember(Long teamId, Long userId) {
        boolean member = !jdbcClient
                .sql("SELECT 1 FROM team_members WHERE team_id = :teamId AND user_id = :userId AND status = 'ACTIVE'")
                .param("teamId", teamId)
                .param("userId", userId)
                .query(Integer.class).list().isEmpty();
        if (!member) {
            throw invalid("담당자는 이 팀의 멤버여야 합니다.");
        }
    }

    // 본인에게 맡긴 건 알리지 않음
    private void notifyAssigned(Detail issue, Long assigneeId, Long actorId) {
        if (assigneeId == null || assigneeId.equals(actorId)) {
            return;
        }
        notificationRepository.save(assigneeId, issue.teamId(), "ISSUE_ASSIGNED", Map.of(
                "issueId", issue.issueId(), "label", label(issue.issueNo()), "title", issue.title(),
                "projectId", issue.projectId()));
    }

    private static String label(int issueNo) {
        return "I-%02d".formatted(issueNo);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
