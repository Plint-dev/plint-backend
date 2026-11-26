package com.plint.domain.matching.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.matching.dto.JobPostDetailResponse;
import com.plint.domain.matching.dto.JobPostDetailResponse.MatchDetail;
import com.plint.domain.matching.dto.JobPostListResponse;
import com.plint.domain.matching.dto.JobPostRequest;
import com.plint.domain.matching.dto.JobPostRequest.RoleCount;
import com.plint.domain.matching.dto.JobPostStatusResponse;
import com.plint.domain.matching.dto.JobPostUpdateRequest;
import com.plint.domain.matching.dto.Period;
import com.plint.domain.matching.dto.PostRole;
import com.plint.domain.matching.dto.TeamJobPostResponse;
import com.plint.domain.matching.repository.ApplicationRepository;
import com.plint.domain.matching.repository.JobPostRepository;
import com.plint.domain.matching.repository.JobPostRepository.Fields;
import com.plint.domain.matching.repository.JobPostRepository.Post;
import com.plint.domain.matching.service.JobPostMatch.Profile;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 팀원 모집 공고 (MAT-01 ~ 06). 작성 · 수정 · 삭제는 대표 관리자만.
 * 임시 저장(DRAFT)은 빈 칸을 허용하고 올린 공고(OPEN)는 필수 칸(기술 스택 1개 이상 포함)을 모두 채워야 함. 마감(CLOSED)한 공고는 고칠 수 없음.
 * 팀당 여러 공고를 동시에 올릴 수 있고, 올린 공고는 제목이 필수.
 * 마감일이 지난 공고는 목록에서 빠짐 (상태는 그대로)
 */
@Service
@RequiredArgsConstructor
public class JobPostService {

    static final int MAX_QUESTIONS = 3;
    static final int MAX_SIZE = 50;
    private static final int TITLE_LIMIT = 60;
    private static final int INTRO_LIMIT = 2000;
    private static final int SKILL_LIMIT = 50;
    private static final int QUESTION_LIMIT = 300;
    private static final String DRAFT = "DRAFT";
    private static final String OPEN = "OPEN";
    private static final String CLOSED = "CLOSED";
    private static final Set<String> ROLES = Set.of("PLANNER", "FRONTEND", "BACKEND", "DESIGN", "QA");
    private static final Set<String> WORK_TYPES = Set.of("ONLINE", "OFFLINE", "BOTH");
    private static final Set<String> SORTS = Set.of("latest", "oldest", "views", "deadline", "match");
    private static final List<String> COUNTED = List.of("APPLIED", "DOC_PASSED", "INTERVIEW", "ACCEPTED", "REJECTED");

    private final JobPostRepository jobPostRepository;
    private final ApplicationRepository applicationRepository;
    private final TeamPermission teamPermission;

    // ---- MAT-01 작성

    @Transactional
    public JobPostStatusResponse create(Long userId, Long teamId, JobPostRequest request) {
        teamPermission.requireOwner(userId, teamId);
        if (request == null || request.publish() == null) {
            throw invalid("publish(임시 저장 false / 올리기 true)를 보내 주세요.");
        }
        String status = request.publish() ? OPEN : DRAFT;
        Map<String, Integer> roles = roles(request.roles());
        Fields fields = new Fields(blankToNull(request.title()), trim(request.intro()), request.periodStart(),
                request.periodEnd(), blankToNull(request.workType()), skills(request.skills()), questions(request.questions()),
                Boolean.TRUE.equals(request.hasInterview()), request.deadline());
        validate(fields, roles, OPEN.equals(status), request.hasInterview() != null);

        Long postId = jobPostRepository.insert(teamId, fields, status);
        jobPostRepository.syncRoles(postId, roles);
        return new JobPostStatusResponse(postId, status);
    }

    // ---- MAT-02 우리 팀 공고

    @Transactional(readOnly = true)
    public List<TeamJobPostResponse> teamPosts(Long userId, Long teamId) {
        teamPermission.requireMember(userId, teamId);
        Map<Long, Map<String, Integer>> counts = jobPostRepository.applicationCounts(teamId);
        return jobPostRepository.findByTeam(teamId).stream()
                .map(post -> {
                    Map<String, Integer> byStatus = new LinkedHashMap<>();
                    Map<String, Integer> found = counts.getOrDefault(post.postId(), Map.of());
                    COUNTED.forEach(status -> byStatus.put(status, found.getOrDefault(status, 0)));
                    return new TeamJobPostResponse(post.postId(), post.fields().title(), roleCounts(post), post.status(),
                            post.fields().deadline(), byStatus);
                })
                .toList();
    }

    // ---- MAT-03 목록

    /**
     * @param roles  비우면 내 프로필 역할 (프로필도 비면 거르지 않음)
     * @param skills 비우면 내 프로필 기술 (프로필도 비면 거르지 않음)
     * @param sort   match(기본) / deadline / latest
     */
    /**
     * @param q 제목 · 팀 이름 검색어
     * @param roles · skills · workTypes 비우면 거르지 않음 (여러 개면 하나라도 맞으면 보임)
     */
    public record ListQuery(String q, List<String> roles, List<String> skills, List<String> workTypes, String sort,
                            int page, int size) {
    }

    @Transactional(readOnly = true)
    public JobPostListResponse list(Long userId, ListQuery query) {
        String sort = query.sort() == null || query.sort().isBlank() ? "latest" : query.sort();
        if (!SORTS.contains(sort)) {
            throw invalid("정렬 값이 올바르지 않습니다.");
        }
        if (query.page() < 1 || query.size() < 1 || query.size() > MAX_SIZE) {
            throw invalid("page는 1 이상, size는 1 ~ " + MAX_SIZE + "로 보내 주세요.");
        }
        List<String> workTypes = blankToEmpty(query.workTypes());
        workTypes.forEach(workType -> checkOneOf(workType, WORK_TYPES, "진행 방식"));
        List<String> roles = blankToEmpty(query.roles());
        roles.forEach(role -> checkOneOf(role, ROLES, "역할"));
        List<String> skills = blankToEmpty(query.skills());
        String keyword = query.q() == null ? "" : query.q().strip().toLowerCase(Locale.ROOT);

        Profile profile = jobPostRepository.profile(userId);

        record Scored(Post post, int matched) {
        }
        List<Scored> scored = new ArrayList<>();
        for (Post post : jobPostRepository.findOpen(LocalDate.now(KstTime.ZONE))) {
            Fields fields = post.fields();
            // 온 · 오프라인 모두인 공고는 어느 쪽을 골라도 보임
            if (!workTypes.isEmpty() && !workTypes.contains(fields.workType())
                    && !("BOTH".equals(fields.workType()) && (workTypes.contains("ONLINE")
                    || workTypes.contains("OFFLINE")))) {
                continue;
            }
            if (!roles.isEmpty() && post.roles().stream().noneMatch(role -> roles.contains(role.role()))) {
                continue;
            }
            if (!skills.isEmpty() && !JobPostMatch.overlaps(fields.skills(), skills)) {
                continue;
            }
            if (!keyword.isEmpty() && !contains(fields.title(), keyword) && !contains(post.teamName(), keyword)) {
                continue;
            }
            scored.add(new Scored(post, JobPostMatch.count(JobPostMatch.detail(matchPost(post), profile))));
        }

        Comparator<Scored> byDeadline = Comparator.comparing(item -> item.post().fields().deadline(),
                Comparator.nullsLast(Comparator.naturalOrder()));
        Comparator<Scored> latest = Comparator.comparing((Scored item) -> item.post().createdAt()).reversed()
                .thenComparing(Comparator.comparing((Scored item) -> item.post().postId()).reversed());
        Comparator<Scored> oldest = Comparator.comparing((Scored item) -> item.post().createdAt())
                .thenComparing(item -> item.post().postId());
        scored.sort(switch (sort) {
            case "oldest" -> oldest;
            case "views" -> Comparator.comparingInt((Scored item) -> item.post().viewCount()).reversed()
                    .thenComparing(latest);
            case "deadline" -> byDeadline.thenComparing(latest);
            case "match" -> Comparator.comparingInt(Scored::matched).reversed().thenComparing(byDeadline)
                    .thenComparing(latest);
            default -> latest;
        });

        int total = scored.size();
        int from = (int) Math.min((query.page() - 1L) * query.size(), total);
        List<Scored> page = scored.subList(from, Math.min(from + query.size(), total));
        Set<Long> applied = jobPostRepository.appliedPostIds(userId,
                page.stream().map(item -> item.post().postId()).toList());
        List<JobPostListResponse.Item> items = page.stream()
                .map(item -> {
                    Post post = item.post();
                    Fields fields = post.fields();
                    return new JobPostListResponse.Item(post.postId(), fields.title(), post.teamName(), post.roles(),
                            fields.workType(), period(fields), fields.skills(),
                            new JobPostListResponse.Match(item.matched(), JobPostMatch.TOTAL), fields.deadline(),
                            applied.contains(post.postId()),
                            post.createdAt().atZoneSameInstant(KstTime.ZONE).toOffsetDateTime(), post.viewCount());
                })
                .toList();
        return new JobPostListResponse(items, query.page(), query.size(), total,
                (int) Math.ceil(total / (double) query.size()));
    }

    // ---- MAT-04 상세

    /**
     * 로그인한 사람 누구나. 임시 저장한 공고는 그 팀 멤버만 (다른 사람에게는 없는 공고)
     */
    @Transactional
    public JobPostDetailResponse detail(Long userId, Long postId) {
        Post post = jobPostRepository.find(postId).orElseThrow(JobPostService::notFound);
        boolean myTeamPost = jobPostRepository.isActiveMember(userId, post.teamId());
        if (DRAFT.equals(post.status()) && !myTeamPost) {
            throw notFound();
        }
        // 조회 수는 다른 팀 사람이 볼 때만
        if (!myTeamPost) {
            jobPostRepository.increaseViewCount(post.postId());
        }
        Fields fields = post.fields();
        MatchDetail match = JobPostMatch.detail(matchPost(post), jobPostRepository.profile(userId));
        return new JobPostDetailResponse(post.postId(), fields.title(), post.teamName(), fields.intro(), post.roles(),
                fields.workType(), period(fields), fields.skills(), fields.questions(),
                fields.hasInterview(), fields.deadline(), post.status(), match,
                !jobPostRepository.appliedPostIds(userId, List.of(postId)).isEmpty(), myTeamPost);
    }

    // ---- MAT-05 수정 · 마감

    /**
     * 임시 저장 → 올리기(OPEN), 올린 공고 → 마감(CLOSED)만. 마감한 공고는 고칠 수 없음.
     * 지원서가 있는 역할은 뺄 수 없음
     */
    @Transactional
    public JobPostStatusResponse update(Long userId, Long postId, JobPostUpdateRequest request) {
        Long teamId = jobPostRepository.lockTeamId(postId).orElseThrow(JobPostService::notFound);
        teamPermission.requireOwner(userId, teamId);
        if (request == null) {
            throw invalid("바꿀 칸을 보내 주세요.");
        }
        Post post = jobPostRepository.find(postId).orElseThrow(JobPostService::notFound);
        if (CLOSED.equals(post.status())) {
            throw new BusinessException(ErrorCode.MATCH_409_POST_CLOSED);
        }
        String status = nextStatus(post.status(), request.status());

        Fields before = post.fields();
        Fields fields = new Fields(
                request.title() != null ? blankToNull(request.title()) : before.title(),
                request.intro() != null ? trim(request.intro()) : before.intro(),
                request.periodStartSent() ? request.periodStart() : before.periodStart(),
                request.periodEndSent() ? request.periodEnd() : before.periodEnd(),
                request.workType() != null ? blankToNull(request.workType()) : before.workType(),
                request.skills() != null ? skills(request.skills()) : before.skills(),
                request.questions() != null ? questions(request.questions()) : before.questions(),
                request.hasInterview() != null ? request.hasInterview() : before.hasInterview(),
                request.deadline() != null ? request.deadline() : before.deadline());
        Map<String, Integer> roles = request.roles() != null ? roles(request.roles()) : currentRoles(post);
        // 마감만 할 때는 칸을 다시 검사하지 않음
        boolean onlyClosing = CLOSED.equals(status) && sameFields(before, fields) && request.roles() == null;
        if (!onlyClosing) {
            validate(fields, roles, !DRAFT.equals(status), true);
        }
        if (request.roles() != null) {
            List<String> blocked = jobPostRepository.rolesWithApplications(postId, roles.keySet());
            if (!blocked.isEmpty()) {
                throw invalid("지원자가 있는 역할(%s)은 뺄 수 없습니다.".formatted(String.join(", ", blocked)));
            }
            jobPostRepository.syncRoles(postId, roles);
        }
        jobPostRepository.update(postId, fields, status);
        if (CLOSED.equals(status)) {
            // 마감한 공고의 (합격하지 않은) 지원서는 30일 뒤 삭제
            applicationRepository.schedulePurgeForClosedPost(postId,
                    LocalDate.now(KstTime.ZONE).plusDays(ApplicationService.PURGE_DAYS));
        }
        return new JobPostStatusResponse(postId, status);
    }

    private static String nextStatus(String current, String requested) {
        if (requested == null || requested.equals(current)) {
            return current;
        }
        if (OPEN.equals(requested) && DRAFT.equals(current)) {
            return OPEN;
        }
        if (CLOSED.equals(requested) && OPEN.equals(current)) {
            return CLOSED;
        }
        if (CLOSED.equals(requested)) {
            throw invalid("임시 저장한 공고는 마감할 수 없습니다. 올리거나 삭제해 주세요.");
        }
        if (DRAFT.equals(requested)) {
            throw invalid("올린 공고는 임시 저장으로 되돌릴 수 없습니다. 마감해 주세요.");
        }
        throw invalid("status는 OPEN / CLOSED 중에서 보내 주세요.");
    }

    // ---- MAT-06 삭제

    /**
     * 지원 기록(지원서 · 메모 · 면접 시간)도 함께 삭제 (FK ON DELETE CASCADE)
     */
    @Transactional
    public void delete(Long userId, Long postId) {
        Long teamId = jobPostRepository.lockTeamId(postId).orElseThrow(JobPostService::notFound);
        teamPermission.requireOwner(userId, teamId);
        jobPostRepository.delete(postId);
    }

    // ---- 검사

    /**
     * @param full                 올리는 공고면 필수 칸을 모두 검사 (임시 저장은 값 형식만)
     * @param hasInterviewProvided 면접 여부를 보냈는지 (작성 시 필수)
     */
    private static void validate(Fields fields, Map<String, Integer> roles, boolean full, boolean hasInterviewProvided) {
        checkOneOf(fields.workType(), WORK_TYPES, "진행 방식");
        if (fields.periodStart() != null && fields.periodEnd() != null
                && fields.periodStart().isAfter(fields.periodEnd())) {
            throw invalid("진행 기간의 시작 달이 끝 달보다 늦습니다.");
        }
        if (fields.title() != null && fields.title().length() > TITLE_LIMIT) {
            throw invalid("공고 제목은 %d자까지 쓸 수 있습니다.".formatted(TITLE_LIMIT));
        }
        if (fields.intro() != null && fields.intro().length() > INTRO_LIMIT) {
            throw invalid("소개는 %d자까지 쓸 수 있습니다.".formatted(INTRO_LIMIT));
        }
        if (!full) {
            return;
        }
        if (fields.title() == null) {
            throw invalid("공고 제목을 입력해 주세요.");
        }
        if (roles.isEmpty()) {
            throw invalid("모집 역할을 하나 이상 골라 주세요.");
        }
        if (fields.intro() == null || fields.intro().isEmpty()) {
            throw invalid("소개를 입력해 주세요.");
        }
        // 기간은 미정(null)이어도 올릴 수 있음
        if (fields.workType() == null || fields.deadline() == null || !hasInterviewProvided) {
            throw invalid("진행 방식 · 면접 여부 · 마감일을 모두 입력해 주세요.");
        }
        if (fields.skills().isEmpty()) {
            throw invalid("필요한 기술 스택을 최소 1개 이상 추가해 주세요.");
        }
        if (fields.deadline().isBefore(LocalDate.now(KstTime.ZONE))) {
            throw invalid("마감일은 오늘 이후로 정해 주세요.");
        }
    }

    // 역할 → 인원 (보낸 순서대로). 같은 역할 두 번 · 인원 0 이하는 안 됨
    private static Map<String, Integer> roles(List<RoleCount> requested) {
        Map<String, Integer> roles = new LinkedHashMap<>();
        if (requested == null) {
            return roles;
        }
        for (RoleCount role : requested) {
            if (role == null || role.role() == null) {
                throw invalid("모집 역할을 골라 주세요.");
            }
            checkOneOf(role.role(), ROLES, "역할");
            if (role.headcount() == null || role.headcount() < 1 || role.headcount() > 99) {
                throw invalid("모집 인원은 1 ~ 99명으로 입력해 주세요.");
            }
            if (roles.put(role.role(), role.headcount()) != null) {
                throw invalid("같은 역할이 두 번 들어 있습니다.");
            }
        }
        return roles;
    }

    private static Map<String, Integer> currentRoles(Post post) {
        Map<String, Integer> roles = new LinkedHashMap<>();
        post.roles().forEach(role -> roles.put(role.role(), role.headcount()));
        return roles;
    }

    private static List<String> skills(List<String> requested) {
        if (requested == null) {
            return List.of();
        }
        LinkedHashSet<String> skills = new LinkedHashSet<>();
        for (String skill : requested) {
            String trimmed = trim(skill);
            if (trimmed == null || trimmed.isEmpty()) {
                continue;
            }
            if (trimmed.length() > SKILL_LIMIT) {
                throw invalid("기술 이름은 %d자까지 쓸 수 있습니다.".formatted(SKILL_LIMIT));
            }
            skills.add(trimmed);
        }
        return List.copyOf(skills);
    }

    private static List<String> questions(List<String> requested) {
        if (requested == null) {
            return List.of();
        }
        List<String> questions = requested.stream().map(JobPostService::trim)
                .filter(question -> question != null && !question.isEmpty())
                .toList();
        if (questions.size() > MAX_QUESTIONS) {
            throw invalid("팀 질문은 %d개까지 넣을 수 있습니다.".formatted(MAX_QUESTIONS));
        }
        if (questions.stream().anyMatch(question -> question.length() > QUESTION_LIMIT)) {
            throw invalid("팀 질문은 %d자까지 쓸 수 있습니다.".formatted(QUESTION_LIMIT));
        }
        return questions;
    }

    private static boolean sameFields(Fields a, Fields b) {
        return a.equals(b);
    }

    private static JobPostMatch.Post matchPost(Post post) {
        return new JobPostMatch.Post(post.roles().stream().map(PostRole::role).toList(), post.fields().skills(),
                post.fields().workType());
    }

    private static List<RoleCount> roleCounts(Post post) {
        return post.roles().stream().map(role -> new RoleCount(role.role(), role.headcount())).toList();
    }

    private static Period period(Fields fields) {
        return new Period(fields.periodStart(), fields.periodEnd());
    }

    private static void checkOneOf(String value, Set<String> allowed, String name) {
        if (value != null && !value.isBlank() && !allowed.contains(value)) {
            throw invalid("%s 값이 올바르지 않습니다: %s".formatted(name, value));
        }
    }

    private static boolean contains(String text, String keyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private static List<String> blankToEmpty(List<String> values) {
        return values == null ? List.of() : values.stream().filter(value -> value != null && !value.isBlank()).toList();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.MATCH_404_POST_NOT_FOUND);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
