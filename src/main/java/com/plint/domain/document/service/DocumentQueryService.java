package com.plint.domain.document.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.document.dto.ReviewResponse;
import com.plint.domain.document.dto.VersionDetailResponse;
import com.plint.domain.document.dto.VersionDetailResponse.ExtractionCheck;
import com.plint.domain.document.dto.VersionSummaryResponse;
import com.plint.domain.document.entity.DocumentVersion;
import com.plint.domain.document.entity.DocumentVersionStatus;
import com.plint.domain.document.repository.DocumentVersionRepository;
import com.plint.domain.document.repository.ReviewQueryRepository;
import com.plint.domain.document.repository.ReviewQueryRepository.IssueRow;
import com.plint.domain.document.repository.ReviewQueryRepository.LinkRow;
import com.plint.domain.project.entity.Project;
import com.plint.domain.project.repository.ProjectRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;
import com.plint.infra.storage.FileStorage;

/**
 * 버전 목록 (DOC-03) · 버전 원문 (DOC-04) · 원문 검토 (DOC-10) 조회
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DocumentQueryService {

    private static final Duration FILE_URL_VALIDITY = Duration.ofMinutes(10);
    private static final Set<String> OPEN = Set.of("DISCUSSION", "REQUESTING", "HELD");
    private static final String FIELD_ALL = "ALL";
    private static final List<String> FIELD_ORDER = List.of("POLICY", "UX", "TECH");
    private static final String STATUS_OPEN = "OPEN";
    private static final String STATUS_RESOLVED = "RESOLVED";

    private final DocumentVersionRepository documentVersionRepository;
    private final ProjectRepository projectRepository;
    private final ReviewQueryRepository reviewQueryRepository;
    private final TeamPermission teamPermission;
    private final FileStorage fileStorage;
    private final ObjectMapper objectMapper;
    private final AiJobRepository aiJobRepository;

    /**
     * 기획 직무만. 최신순
     */
    public List<VersionSummaryResponse> versions(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        if (!membership.hasJob(Job.PLANNER)) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "기획 직무만 볼 수 있습니다.");
        }
        List<DocumentVersion> versions = new ArrayList<>(
                documentVersionRepository.findAllByProjectIdOrderByMajorDescMinorDesc(projectId));
        // 새 버전을 올리고 분석 전(추출 확인 중)에 두고 나간 버전은 목록에서 뺌 (다음 새 버전 올리기가 이 버전을 이어 씀)
        if (versions.size() > 1 && versions.getFirst().isDraft()) {
            versions.removeFirst();
        }
        List<VersionSummaryResponse> result = new ArrayList<>();
        for (int i = 0; i < versions.size(); i++) {
            DocumentVersion version = versions.get(i);
            result.add(new VersionSummaryResponse(version.getId(), version.label(), version.getSource(),
                    KstTime.toOffset(version.getCreatedAt()), i == 0,
                    version.getStatus() != DocumentVersionStatus.MATCHING));
        }
        return result;
    }

    /**
     * 프로젝트 팀 멤버 누구나. 이전 버전은 읽기 전용
     */
    public VersionDetailResponse version(Long userId, Long versionId) {
        DocumentVersion version = version(versionId);
        Project project = project(version);
        teamPermission.requireMember(userId, project.getTeamId());
        boolean latest = latest(version);

        DocumentSegmenter.Layout layout = DocumentSegmenter.layout(version.getContent(), project.getName(), objectMapper);
        JsonNode content = objectMapper.readTree(version.getContent());
        List<ExtractionCheck> checks = new ArrayList<>();
        for (JsonNode check : content.path("attrs").path(ExtractionChecks.DOC_ATTR)) {
            int index = check.path("index").asInt();
            int[] range = layout.checkRanges().get(index);
            checks.add(new ExtractionCheck(index, check.path("kind").asString(null),
                    check.path("originalPage").isNumber() ? check.path("originalPage").asInt() : null,
                    range == null ? null : range[0], range == null ? null : range[1],
                    check.path("status").asString(null),
                    check.path(ExtractionChecks.ORIGINAL).isString() ? check.path(ExtractionChecks.ORIGINAL).asString() : null));
        }
        String fileUrl = version.getFileKey() == null ? null
                : fileStorage.temporaryUrl(version.getFileKey(), FILE_URL_VALIDITY);
        Long analysisJobId = aiJobRepository.findFirstByTargetIdAndKindInOrderByIdDesc(version.getId(),
                List.of(AiJobKind.DOC_ANALYZE, AiJobKind.VERSION_MATCH, AiJobKind.REVERIFY)).map(AiJob::getId).orElse(null);
        return new VersionDetailResponse(version.getId(), version.label(), latest, !latest, version.getStatus(),
                layout.sections(), checks, content, version.getContentRevision(), fileUrl, analysisJobId);
    }

    /**
     * 프로젝트 팀 멤버 누구나. 분석이 끝난 버전만
     *
     * @param field  ALL / POLICY / UX / TECH (다른 분야 이슈는 숨기되 심각도 높음은 늘 보임)
     * @param groups CONFLICT / QUALITY / VIOLATION (비우면 전부)
     * @param status OPEN / RESOLVED / ALL
     */
    public ReviewResponse review(Long userId, Long versionId, String field, List<String> groups, String status) {
        DocumentVersion version = version(versionId);
        Project project = project(version);
        teamPermission.requireMember(userId, project.getTeamId());
        if (version.getStatus() != DocumentVersionStatus.READY) {
            throw new BusinessException(ErrorCode.DOC_409_NOT_ANALYZED);
        }
        String fieldFilter = field == null || field.isBlank() ? FIELD_ALL : field;
        String statusFilter = status == null || status.isBlank() ? STATUS_OPEN : status;
        Set<DetectGroup> groupFilter = DetectGroup.parse(groups);

        Map<Long, List<LinkRow>> links = new LinkedHashMap<>();
        for (LinkRow link : reviewQueryRepository.links(project.getId(), versionId)) {
            links.computeIfAbsent(link.issueId(), id -> new ArrayList<>()).add(link);
        }

        // 분야 · 묶음으로 거른 이슈 (진행률은 여기까지 기준)
        List<IssueRow> inScope = new ArrayList<>();
        int hiddenOtherField = 0;
        for (IssueRow issue : reviewQueryRepository.issues(project.getId(), versionId)) {
            if (!groupFilter.isEmpty() && !groupFilter.contains(DetectGroup.of(issue.detectType()))) {
                continue;
            }
            if (!inField(issue, links.getOrDefault(issue.issueId(), List.of()), fieldFilter)) {
                hiddenOtherField++;
                continue;
            }
            inScope.add(issue);
        }
        int open = (int) inScope.stream().filter(issue -> OPEN.contains(issue.status())).count();
        ReviewResponse.Progress progress = new ReviewResponse.Progress(open, inScope.size() - open, inScope.size());

        List<IssueRow> shown = inScope.stream()
                .filter(issue -> switch (statusFilter) {
                    case STATUS_OPEN -> OPEN.contains(issue.status());
                    case STATUS_RESOLVED -> !OPEN.contains(issue.status());
                    default -> true;
                })
                .sorted(Comparator.comparingInt((IssueRow issue) -> severityRank(issue.severity()))
                        .thenComparing(issue -> documentOrder(issue, links), Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparingInt(IssueRow::issueNo))
                .toList();

        Set<Long> requestedToMe = reviewQueryRepository.requestedTo(userId, project.getId());
        Set<Long> changed = reviewQueryRepository.changedSincePrevious(project.getId(), versionId);
        List<ReviewResponse.Issue> issues = new ArrayList<>();
        List<ReviewResponse.QuoteMark> quoteMarks = new ArrayList<>();
        List<ReviewResponse.MissingNote> missingNotes = new ArrayList<>();
        Map<Long, MarkBuilder> marks = new LinkedHashMap<>();
        for (int i = 0; i < shown.size(); i++) {
            IssueRow issue = shown.get(i);
            int no = i + 1;
            List<LinkRow> issueLinks = links.getOrDefault(issue.issueId(), List.of());
            String location = issueLinks.stream().map(LinkRow::sectionTitle).filter(title -> title != null)
                    .findFirst().orElse(null);
            issues.add(new ReviewResponse.Issue(issue.issueId(), no, issueLabel(issue.issueNo()), issue.title(),
                    issue.summary(), issue.detectType(), issue.severity(), location, fieldsOf(issueLinks),
                    requestedToMe.contains(issue.issueId())));
            for (LinkRow link : issueLinks) {
                if (link.start() != null && link.end() != null) {
                    marks.computeIfAbsent(link.requirementId(), id -> new MarkBuilder(link)).issueNos.add(no);
                }
            }
            if (issue.quoteStart() != null && issue.quoteEnd() != null) {
                quoteMarks.add(new ReviewResponse.QuoteMark(issue.issueId(), issueLabel(issue.issueNo()),
                        issue.quoteStart(), issue.quoteEnd(), issue.status()));
            }
            if ("MISSING".equals(issue.detectType())) {
                missingNotes.add(new ReviewResponse.MissingNote(location, issue.issueId(), "빠진 내용: " + issue.title()));
            }
        }
        List<ReviewResponse.Mark> markList = marks.values().stream()
                .sorted(Comparator.comparingInt((MarkBuilder mark) -> mark.link.start()))
                .map(mark -> new ReviewResponse.Mark(mark.link.requirementId(), requirementLabel(mark.link.reqNo()),
                        mark.link.start(), mark.link.end(), List.copyOf(mark.issueNos),
                        changed.contains(mark.link.requirementId()),
                        !FIELD_ALL.equals(fieldFilter) && !mark.link.fields().contains(fieldFilter)))
                .toList();
        return new ReviewResponse(markList, quoteMarks, missingNotes, issues, progress, hiddenOtherField);
    }

    /**
     * 화면의 문제 표시 묶음: ↔ 충돌 / ? 품질(누락 · 조건 미비 · 모호) / ! 기준 위반(법 · 팀 규칙)
     */
    enum DetectGroup {
        CONFLICT,
        QUALITY,
        VIOLATION;

        static DetectGroup of(String detectType) {
            if (detectType == null) {
                return null;
            }
            return switch (detectType) {
                case "CONTRADICTION", "NUMERIC", "PRIORITY" -> CONFLICT;
                case "TEAM_RULE", "LEGAL" -> VIOLATION;
                default -> QUALITY; // AMBIGUOUS · MISSING · INFEASIBLE
            };
        }

        static Set<DetectGroup> parse(List<String> groups) {
            Set<DetectGroup> result = new LinkedHashSet<>();
            if (groups != null) {
                for (String group : groups) {
                    try {
                        result.add(valueOf(group));
                    } catch (IllegalArgumentException e) {
                        throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                                "detectGroups는 CONFLICT / QUALITY / VIOLATION 중에서 보내 주세요.");
                    }
                }
            }
            return result;
        }
    }

    private static final class MarkBuilder {
        private final LinkRow link;
        private final Set<Integer> issueNos = new TreeSet<>();

        private MarkBuilder(LinkRow link) {
            this.link = link;
        }
    }

    // 다른 분야만 걸린 이슈는 숨김. 심각도 높음 · 분야를 알 수 없는 이슈(요구사항 없음)는 늘 보임
    // 걸린 요구사항들의 분야를 정해진 순서로 (중복 없이)
    private static List<String> fieldsOf(List<LinkRow> links) {
        return FIELD_ORDER.stream()
                .filter(field -> links.stream().anyMatch(link -> link.fields().contains(field)))
                .toList();
    }

    private static boolean inField(IssueRow issue, List<LinkRow> links, String field) {
        if (FIELD_ALL.equals(field) || "HIGH".equals(issue.severity()) || links.isEmpty()) {
            return true;
        }
        return links.stream().anyMatch(link -> link.fields().contains(field));
    }

    private static int severityRank(String severity) {
        if (severity == null) {
            return 3;
        }
        return switch (severity) {
            case "HIGH" -> 0;
            case "MEDIUM" -> 1;
            default -> 2;
        };
    }

    // 걸린 요구사항 중 가장 앞 위치, 없으면 고른 문장 위치
    private static Integer documentOrder(IssueRow issue, Map<Long, List<LinkRow>> links) {
        return links.getOrDefault(issue.issueId(), List.of()).stream()
                .map(LinkRow::start).filter(start -> start != null).min(Integer::compare)
                .orElse(issue.quoteStart());
    }

    private static String issueLabel(int issueNo) {
        return "I-%02d".formatted(issueNo);
    }

    private static String requirementLabel(int reqNo) {
        return "R-%02d".formatted(reqNo);
    }

    private DocumentVersion version(Long versionId) {
        return documentVersionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
    }

    private Project project(DocumentVersion version) {
        return projectRepository.findById(version.getProjectId())
                .orElseThrow(() -> new BusinessException(ErrorCode.DOC_404_VERSION_NOT_FOUND));
    }

    private boolean latest(DocumentVersion version) {
        return documentVersionRepository.findFirstByProjectIdOrderByMajorDescMinorDesc(version.getProjectId())
                .map(found -> found.getId().equals(version.getId()))
                .orElse(false);
    }
}
