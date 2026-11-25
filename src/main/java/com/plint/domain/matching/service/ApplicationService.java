package com.plint.domain.matching.service;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.invite.entity.TeamInvite;
import com.plint.domain.invite.repository.TeamInviteRepository;
import com.plint.domain.matching.dto.ApplicantListResponse;
import com.plint.domain.matching.dto.ApplicationDetailResponse;
import com.plint.domain.matching.dto.ApplicationRequest;
import com.plint.domain.matching.dto.ApplicationStatusResponse;
import com.plint.domain.matching.dto.InterviewSlotResponse;
import com.plint.domain.matching.dto.MyApplicationResponse;
import com.plint.domain.matching.dto.NoteResponse;
import com.plint.domain.matching.dto.PostRole;
import com.plint.domain.matching.dto.ProfileResponse;
import com.plint.domain.matching.repository.ApplicationRepository;
import com.plint.domain.matching.repository.ApplicationRepository.Application;
import com.plint.domain.matching.repository.JobPostRepository;
import com.plint.domain.matching.repository.JobPostRepository.Post;
import com.plint.domain.matching.repository.ProfileRepository;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 지원 (MAT-11 ~ 17).
 * 단계는 한 단계씩 (APPLIED → DOC_PASSED → (면접 있는 공고만) INTERVIEW → ACCEPTED, 정책서 17d), 어느 단계에서나 REJECTED.
 * 면접 단계는 면접 시간을 연 뒤에만. 합격 · 불합격은 되돌릴 수 없음. 지원 취소는 CANCELED로 남기고(정책서 18e) 모집 중이면 다시 지원 가능.
 * 합격하면 지원자 이메일 · 지원 역할로 팀 초대를 만들고(수락 규칙은 일반 초대와 같음: 팀 도메인 · 초대 메일 확인),
 * 지원서는 불합격 확정 또는 공고 마감 중 늦은 날 + 30일에 삭제
 */
@Service
@RequiredArgsConstructor
public class ApplicationService {

    public static final int PURGE_DAYS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ANSWER_LIMIT = 2000;
    private static final int NOTE_LIMIT = 1000;
    private static final String DRAFT = "DRAFT";
    private static final String APPLIED = "APPLIED";
    private static final String ACCEPTED = "ACCEPTED";
    private static final String REJECTED = "REJECTED";
    private static final String INTERVIEW = "INTERVIEW";
    private static final String DOC_PASSED = "DOC_PASSED";
    private static final String CANCELED = "CANCELED";
    private static final List<String> STAGES = List.of(APPLIED, DOC_PASSED, INTERVIEW, ACCEPTED);
    private static final List<String> TABS = List.of(APPLIED, DOC_PASSED, INTERVIEW, ACCEPTED, REJECTED);

    private final ApplicationRepository applicationRepository;
    private final JobPostRepository jobPostRepository;
    private final ProfileRepository profileRepository;
    private final TeamInviteRepository teamInviteRepository;
    private final NotificationRepository notificationRepository;
    private final TeamPermission teamPermission;

    // ---- MAT-11 지원하기

    @Transactional
    public ApplicationStatusResponse apply(Long userId, Long postId, ApplicationRequest request) {
        Post post = jobPostRepository.find(postId)
                .filter(found -> !"DRAFT".equals(found.status()))
                .orElseThrow(() -> new BusinessException(ErrorCode.MATCH_404_POST_NOT_FOUND));
        if (!"OPEN".equals(post.status()) || (post.fields().deadline() != null
                && post.fields().deadline().isBefore(LocalDate.now(KstTime.ZONE)))) {
            throw new BusinessException(ErrorCode.MATCH_409_POST_CLOSED, "모집이 마감된 공고입니다.");
        }
        if (request == null || request.submit() == null || request.postRoleId() == null) {
            throw invalid("지원할 역할(postRoleId)과 submit(임시 저장 false / 지원하기 true)을 보내 주세요.");
        }
        PostRole role = post.roles().stream()
                .filter(found -> found.postRoleId().equals(request.postRoleId()))
                .findFirst()
                .orElseThrow(() -> invalid("이 공고의 모집 역할이 아닙니다."));
        // 고른 지원용 프로필 (안 고르면 기본 프로필)
        ProfileResponse profile = profileRepository.find(userId, request.profileId())
                .filter(ProfileResponse::exists)
                .orElseThrow(() -> request.profileId() == null
                        ? new BusinessException(ErrorCode.MATCH_400_PROFILE_REQUIRED)
                        : new BusinessException(ErrorCode.MATCH_404_PROFILE_NOT_FOUND));
        if (applicationRepository.isJoined(post.teamId(), userId)) {
            throw new BusinessException(ErrorCode.TEAM_409_ALREADY_MEMBER);
        }
        boolean submit = request.submit();
        boolean consent = Boolean.TRUE.equals(request.consent());
        if (submit && !consent) {
            throw new BusinessException(ErrorCode.MATCH_400_CONSENT_REQUIRED);
        }
        Map<Integer, String> answers = answers(request.answers(), post.fields().questions().size());
        String status = submit ? APPLIED : DRAFT;

        Optional<Application> existing = applicationRepository.findByRoleAndApplicant(role.postRoleId(), userId);
        Long applicationId;
        if (existing.isPresent()) {
            // 임시 저장했거나 취소했던 지원서는 다시 씀 (취소 뒤 다시 지원)
            if (!DRAFT.equals(existing.get().status()) && !CANCELED.equals(existing.get().status())) {
                throw new BusinessException(ErrorCode.MATCH_409_ALREADY_APPLIED);
            }
            applicationId = existing.get().applicationId();
            applicationRepository.updateDraft(applicationId, status, snapshot(profile), answers, consent);
        } else {
            applicationId = applicationRepository.insert(role.postRoleId(), userId, status, snapshot(profile), answers,
                    consent);
        }
        if (submit) {
            applicationRepository.ownerId(post.teamId()).ifPresent(ownerId ->
                    notificationRepository.save(ownerId, post.teamId(), "NEW_APPLICANT", Map.of(
                            "applicationId", applicationId, "postId", postId, "name", profile.name(),
                            "role", role.role())));
        }
        return new ApplicationStatusResponse(applicationId, status);
    }

    // ---- MAT-12 지원 취소

    /**
     * 지원자 본인만. 임시 저장은 지움, 제출한 지원은 CANCELED로 남기고 30일 뒤 삭제 (열린 면접 시간은 닫음).
     * 합격 · 불합격한 지원은 취소 못 함
     */
    @Transactional
    public void cancel(Long userId, Long applicationId) {
        Application application = applicationRepository.findForUpdate(applicationId)
                .filter(found -> found.applicantId().equals(userId))
                .orElseThrow(ApplicationService::notFound);
        switch (application.status()) {
            case DRAFT -> applicationRepository.delete(applicationId);
            case ACCEPTED -> throw new BusinessException(ErrorCode.MATCH_409_ALREADY_ACCEPTED);
            case REJECTED, CANCELED -> throw new BusinessException(ErrorCode.MATCH_409_INVALID_STAGE,
                    "이미 결과가 나왔거나 취소한 지원입니다.");
            default -> {
                applicationRepository.updateStatus(applicationId, CANCELED,
                        LocalDate.now(KstTime.ZONE).plusDays(PURGE_DAYS));
                applicationRepository.expireOpenSlots(applicationId);
            }
        }
    }

    // ---- MAT-13 내 지원 현황

    @Transactional(readOnly = true)
    public List<MyApplicationResponse> mine(Long userId) {
        String email = profileRepository.find(userId).map(ProfileResponse::email).orElse(null);
        LocalDateTime now = LocalDateTime.now();
        return applicationRepository.findByApplicant(userId).stream()
                .map(application -> new MyApplicationResponse(application.applicationId(), application.postId(),
                        application.postTitle(),
                        application.teamName(), application.role(), application.status(),
                        action(application, email, now)))
                .toList();
    }

    /**
     * 면접 시간이 열렸고 아직 안 골랐으면 PICK_INTERVIEW, 합격해 초대가 살아 있으면 JOIN_TEAM
     */
    private MyApplicationResponse.Action action(Application application, String email, LocalDateTime now) {
        if (ACCEPTED.equals(application.status())) {
            return email == null ? null : applicationRepository.openInviteToken(application.teamId(), email)
                    .map(token -> new MyApplicationResponse.Action("JOIN_TEAM", null, token))
                    .orElse(null);
        }
        if (DRAFT.equals(application.status()) || REJECTED.equals(application.status())
                || CANCELED.equals(application.status())) {
            return null;
        }
        List<InterviewSlotResponse> slots = applicationRepository.slots(application.applicationId());
        if (slots.stream().anyMatch(slot -> "SELECTED".equals(slot.status()))) {
            return null;
        }
        return slots.stream()
                .filter(slot -> "OPEN".equals(slot.status()) && slot.startAt().toInstant().isAfter(Instant.now()))
                .map(slot -> slot.startAt().atZoneSameInstant(KstTime.ZONE).toLocalDate())
                .max(LocalDate::compareTo)
                .map(until -> new MyApplicationResponse.Action("PICK_INTERVIEW", until, null))
                .orElse(null);
    }

    // ---- MAT-14 지원자 목록

    /**
     * 팀 멤버 누구나. 임시 저장은 보이지 않음
     *
     * @param status 단계 탭 (기본 APPLIED)
     */
    @Transactional(readOnly = true)
    public ApplicantListResponse applicants(Long userId, Long postId, String status) {
        Post post = jobPostRepository.find(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MATCH_404_POST_NOT_FOUND));
        teamPermission.requireMember(userId, post.teamId());
        String tab = status == null || status.isBlank() ? APPLIED : status;
        if (!TABS.contains(tab)) {
            throw invalid("status는 %s 중에서 보내 주세요.".formatted(String.join(" / ", TABS)));
        }
        List<Application> applications = applicationRepository.findSubmittedByPost(postId);
        Map<String, Integer> counts = new LinkedHashMap<>();
        TABS.forEach(name -> counts.put(name, 0));
        applications.forEach(application -> counts.merge(application.status(), 1, Integer::sum));
        List<ApplicantListResponse.Item> items = applications.stream()
                .filter(application -> tab.equals(application.status()))
                .map(application -> new ApplicantListResponse.Item(application.applicationId(),
                        (String) application.snapshot().get("name"), application.role(),
                        strings(application.snapshot().get("skills")), appliedDate(application),
                        applicationRepository.slots(application.applicationId()).stream()
                                .filter(slot -> "SELECTED".equals(slot.status()))
                                .findFirst()
                                .orElse(null)))
                .toList();
        return new ApplicantListResponse(counts, items);
    }

    // ---- MAT-15 지원서 상세

    /**
     * 팀 멤버와 지원자 본인. 이메일은 대표 관리자 · 본인에게만, 메모는 팀에게만. 임시 저장은 본인만
     */
    @Transactional(readOnly = true)
    public ApplicationDetailResponse detail(Long userId, Long applicationId) {
        Application application = applicationRepository.find(applicationId).orElseThrow(ApplicationService::notFound);
        boolean self = application.applicantId().equals(userId);
        TeamMembership membership = null;
        if (!self) {
            if (DRAFT.equals(application.status()) || CANCELED.equals(application.status())) {
                throw notFound();
            }
            membership = teamPermission.requireMember(userId, application.teamId());
        }
        boolean showEmail = self || membership.isOwner();
        Map<String, Object> snapshot = application.snapshot();
        ApplicationDetailResponse.Profile profile = new ApplicationDetailResponse.Profile(
                (String) snapshot.get("name"), showEmail ? (String) snapshot.get("email") : null,
                strings(snapshot.get("roles")), strings(snapshot.get("skills")),
                (String) snapshot.get("availableHours"), (String) snapshot.get("workType"),
                (String) snapshot.get("portfolioUrl"), (String) snapshot.get("githubUrl"));
        List<ApplicationDetailResponse.Answer> answers = new ArrayList<>();
        List<String> questions = application.questions();
        for (int index = 1; index <= questions.size(); index++) {
            answers.add(new ApplicationDetailResponse.Answer(index, questions.get(index - 1),
                    application.answers().get(index)));
        }
        return new ApplicationDetailResponse(application.applicationId(), application.postId(), application.status(),
                application.role(), profile, answers,
                self ? List.of() : applicationRepository.notes(applicationId),
                applicationRepository.slots(applicationId),
                application.consentAt() == null || DRAFT.equals(application.status()) ? null
                        : KstTime.toOffset(application.consentAt()));
    }

    // ---- MAT-16 지원 단계 변경

    @Transactional
    public StageChange changeStage(Long userId, Long applicationId, String status) {
        Application application = applicationRepository.findForUpdate(applicationId)
                .filter(found -> !DRAFT.equals(found.status()) && !CANCELED.equals(found.status()))
                .orElseThrow(ApplicationService::notFound);
        teamPermission.requireOwner(userId, application.teamId());
        if (status == null || !(STAGES.contains(status) || REJECTED.equals(status)) || APPLIED.equals(status)) {
            throw invalid("status는 DOC_PASSED / INTERVIEW / ACCEPTED / REJECTED 중에서 보내 주세요.");
        }
        String current = application.status();
        if (ACCEPTED.equals(current) || REJECTED.equals(current)) {
            throw new BusinessException(ErrorCode.MATCH_409_INVALID_STAGE, "결과가 나온 지원은 단계를 바꿀 수 없습니다.");
        }
        if (!REJECTED.equals(status) && !status.equals(nextStage(current, application.hasInterview()))) {
            throw new BusinessException(ErrorCode.MATCH_409_INVALID_STAGE, "순차적으로 전형 단계를 변경해 주세요.");
        }
        if (INTERVIEW.equals(status) && applicationRepository.slots(applicationId).isEmpty()) {
            throw new BusinessException(ErrorCode.MATCH_409_INVALID_STAGE, "면접 시간표를 먼저 설정해 주세요.");
        }

        LocalDate purgeAfter = REJECTED.equals(status) && "CLOSED".equals(application.postStatus())
                ? LocalDate.now(KstTime.ZONE).plusDays(PURGE_DAYS) : null;
        applicationRepository.updateStatus(applicationId, status, purgeAfter);
        TeamInvite invite = ACCEPTED.equals(status) ? invite(application) : null;
        notificationRepository.save(application.applicantId(), null, "APPLICATION_STAGE", Map.of(
                "applicationId", applicationId, "postId", application.postId(), "teamName", application.teamName(),
                "role", application.role(), "status", status));
        return new StageChange(applicationId, status, invite == null ? null : StageChange.Invite.of(invite),
                (String) application.snapshot().get("email"), application.teamName(), application.role(),
                application.hasInterview());
    }

    // 한 단계씩: 지원 → 서류 통과 → (면접 있는 공고만) 면접 → 합격
    private static String nextStage(String current, boolean hasInterview) {
        return switch (current) {
            case APPLIED -> DOC_PASSED;
            case DOC_PASSED -> hasInterview ? INTERVIEW : ACCEPTED;
            case INTERVIEW -> ACCEPTED;
            default -> null;
        };
    }

    // 합격자 이메일 · 지원 역할로 팀 초대 (이미 팀에 있으면 만들지 않고, 아직 수락 전인 살아 있는 초대가 있으면 그 초대.
    // 다른 계정이 이미 수락한 초대는 링크가 열리지 않으므로 다시 쓰지 않음)
    private TeamInvite invite(Application application) {
        String email = (String) application.snapshot().get("email");
        if (email == null || applicationRepository.isJoined(application.teamId(), application.applicantId())) {
            return null;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        LocalDateTime now = LocalDateTime.now();
        return teamInviteRepository.findByTeamIdAndStatusInOrderByCreatedAtDesc(application.teamId(),
                        List.of(com.plint.domain.invite.entity.TeamInviteStatus.SENT)).stream()
                .filter(invite -> normalized.equals(invite.getEmail()) && invite.getExpiresAt().isAfter(now))
                .findFirst()
                .orElseGet(() -> teamInviteRepository.save(TeamInvite.create(application.teamId(), normalized,
                        List.of(Job.valueOf(application.role())), List.of(), newToken(), now)));
    }

    // ---- MAT-17 메모

    @Transactional
    public NoteResponse addNote(Long userId, Long applicationId, String body) {
        Application application = applicationRepository.find(applicationId)
                .filter(found -> !DRAFT.equals(found.status()) && !CANCELED.equals(found.status()))
                .orElseThrow(ApplicationService::notFound);
        teamPermission.requireMember(userId, application.teamId());
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) {
            throw invalid("메모를 입력해 주세요.");
        }
        if (text.length() > NOTE_LIMIT) {
            throw invalid("메모는 %d자까지 쓸 수 있습니다.".formatted(NOTE_LIMIT));
        }
        return new NoteResponse(applicationRepository.insertNote(applicationId, userId, text));
    }

    // ---- 도우미

    private static Map<Integer, String> answers(List<ApplicationRequest.Answer> requested, int questions) {
        Map<Integer, String> answers = new LinkedHashMap<>();
        if (requested == null) {
            return answers;
        }
        for (ApplicationRequest.Answer answer : requested) {
            if (answer == null || answer.index() == null || answer.index() < 1 || answer.index() > questions) {
                throw invalid("답변의 질문 번호(index)가 올바르지 않습니다.");
            }
            String text = answer.answer() == null ? "" : answer.answer().strip();
            if (text.length() > ANSWER_LIMIT) {
                throw invalid("답변은 %d자까지 쓸 수 있습니다.".formatted(ANSWER_LIMIT));
            }
            if (answers.put(answer.index(), text) != null) {
                throw invalid("같은 질문의 답변이 두 번 들어 있습니다.");
            }
        }
        return answers;
    }

    private static Map<String, Object> snapshot(ProfileResponse profile) {
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("name", profile.name());
        snapshot.put("email", profile.email());
        snapshot.put("roles", profile.roles());
        snapshot.put("skills", profile.skills());
        snapshot.put("availableHours", profile.availableHours());
        snapshot.put("workType", profile.workType());
        snapshot.put("portfolioUrl", profile.portfolioUrl());
        snapshot.put("githubUrl", profile.githubUrl());
        return snapshot;
    }

    private static LocalDate appliedDate(Application application) {
        LocalDateTime at = application.consentAt() == null ? application.createdAt() : application.consentAt();
        return at.toLocalDate();
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object value) {
        return value instanceof List<?> list ? (List<String>) list : List.of();
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.MATCH_404_APPLICATION_NOT_FOUND);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
