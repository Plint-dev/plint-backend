package com.plint.domain.matching.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.matching.dto.InterviewSelectResponse;
import com.plint.domain.matching.dto.InterviewSlotCreateResponse;
import com.plint.domain.matching.dto.InterviewSlotCreateResponse.Warning;
import com.plint.domain.matching.dto.InterviewSlotListResponse;
import com.plint.domain.matching.dto.InterviewSlotRequest;
import com.plint.domain.matching.dto.InterviewSlotResponse;
import com.plint.domain.matching.repository.ApplicationRepository;
import com.plint.domain.matching.repository.ApplicationRepository.Application;
import com.plint.domain.matching.repository.InterviewSlotRepository;
import com.plint.domain.matching.repository.InterviewSlotRepository.Slot;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 면접 시간 (MAT-18 ~ 20). 대표 관리자가 헤더에서 고른 프로젝트 기준으로 시간을 열고(그 프로젝트 팀 일정과 겹치면 경고),
 * 지원자가 고르면 면접 확정 → 그 프로젝트에 면접 일정 추가 · 대표에게 알림. 같은 지원서의 다른 시간은 EXPIRED
 */
@Service
@RequiredArgsConstructor
public class InterviewService {

    private static final Set<Integer> DURATIONS = Set.of(30, 45, 60);
    private static final Set<String> MODES = Set.of("ONLINE", "OFFLINE");
    private static final Set<String> OPENABLE = Set.of("DOC_PASSED", "INTERVIEW");
    private static final int MAX_SLOTS = 10;
    private static final int LOCATION_LIMIT = 500;
    private static final String OPEN = "OPEN";
    private static final String SELECTED = "SELECTED";
    private static final String EXPIRED = "EXPIRED";

    private final ApplicationRepository applicationRepository;
    private final InterviewSlotRepository interviewSlotRepository;
    private final NotificationRepository notificationRepository;
    private final TeamPermission teamPermission;

    // ---- MAT-18 면접 시간 열기

    @Transactional
    public InterviewSlotCreateResponse open(Long userId, Long applicationId, InterviewSlotRequest request) {
        Application application = applicationRepository.findForUpdate(applicationId)
                .filter(found -> !"DRAFT".equals(found.status()))
                .orElseThrow(InterviewService::applicationNotFound);
        teamPermission.requireOwner(userId, application.teamId());
        if (!application.hasInterview()) {
            throw new BusinessException(ErrorCode.MATCH_409_INVALID_STAGE, "면접이 없는 공고입니다.");
        }
        if (!OPENABLE.contains(application.status())) {
            throw new BusinessException(ErrorCode.MATCH_409_INVALID_STAGE, "서류 합격한 지원자에게만 면접 시간을 열 수 있습니다.");
        }
        if (interviewSlotRepository.findByApplication(applicationId).stream()
                .anyMatch(slot -> SELECTED.equals(slot.status()))) {
            throw new BusinessException(ErrorCode.MATCH_409_SLOT_ALREADY_TAKEN, "지원자가 이미 면접 시간을 골랐습니다.");
        }
        if (request == null || request.projectId() == null) {
            throw invalid("헤더에서 고른 프로젝트(projectId)를 보내 주세요.");
        }
        if (!interviewSlotRepository.projectInTeam(request.projectId(), application.teamId())) {
            throw new BusinessException(ErrorCode.PROJECT_404_NOT_FOUND);
        }
        List<OffsetDateTime> starts = request.slots() == null ? List.of() : request.slots();
        if (starts.isEmpty() || starts.size() > MAX_SLOTS || starts.stream().anyMatch(start -> start == null)) {
            throw invalid("면접 시간을 1 ~ %d개 보내 주세요.".formatted(MAX_SLOTS));
        }
        if (request.durationMin() == null || !DURATIONS.contains(request.durationMin())) {
            throw invalid("면접 길이는 30 · 45 · 60분 중에서 골라 주세요.");
        }
        if (request.mode() == null || !MODES.contains(request.mode())) {
            throw invalid("면접 방식은 ONLINE / OFFLINE 중에서 골라 주세요.");
        }
        String location = request.location() == null ? "" : request.location().strip();
        if (location.isEmpty() || location.length() > LOCATION_LIMIT) {
            throw invalid("화상 링크 또는 주소를 %d자 안으로 입력해 주세요.".formatted(LOCATION_LIMIT));
        }
        Instant now = Instant.now();
        Set<Instant> seen = new HashSet<>();
        for (OffsetDateTime start : starts) {
            if (!start.toInstant().isAfter(now)) {
                throw invalid("지난 시각은 면접 시간으로 열 수 없습니다.");
            }
            if (!seen.add(start.toInstant())) {
                throw invalid("같은 면접 시간이 두 번 들어 있습니다.");
            }
        }

        List<Long> slotIds = new ArrayList<>();
        List<Warning> warnings = new ArrayList<>();
        for (int i = 0; i < starts.size(); i++) {
            OffsetDateTime start = starts.get(i);
            slotIds.add(interviewSlotRepository.insert(applicationId, request.projectId(), start,
                    request.durationMin(), request.mode(), location));
            LocalDateTime localStart = start.atZoneSameInstant(KstTime.ZONE).toLocalDateTime();
            int index = i;
            interviewSlotRepository.conflict(request.projectId(), localStart, localStart.plusMinutes(request.durationMin()))
                    .ifPresent(title -> warnings.add(new Warning(index, title)));
        }
        return new InterviewSlotCreateResponse(slotIds, warnings);
    }

    // ---- MAT-19 고를 수 있는 면접 시간

    /**
     * 지원자 본인만. 시작 시각이 지난 열린 시간은 EXPIRED로
     */
    @Transactional(readOnly = true)
    public InterviewSlotListResponse list(Long userId, Long applicationId) {
        Application application = applicationRepository.find(applicationId)
                .orElseThrow(InterviewService::applicationNotFound);
        requireApplicant(application, userId);
        Instant now = Instant.now();
        Long selected = null;
        List<InterviewSlotResponse> slots = new ArrayList<>();
        for (Slot slot : interviewSlotRepository.findByApplication(applicationId)) {
            String status = OPEN.equals(slot.status()) && !slot.startAt().toInstant().isAfter(now) ? EXPIRED
                    : slot.status();
            if (SELECTED.equals(status)) {
                selected = slot.slotId();
            }
            slots.add(new InterviewSlotResponse(slot.slotId(), slot.startAt(), slot.durationMin(), slot.mode(),
                    slot.location(), status));
        }
        return new InterviewSlotListResponse(slots, selected);
    }

    // ---- MAT-20 면접 시간 고르기

    @Transactional
    public InterviewSelectResponse select(Long userId, Long slotId) {
        Slot slot = interviewSlotRepository.find(slotId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MATCH_404_SLOT_NOT_FOUND));
        // 같은 지원서의 시간을 동시에 두 개 고르지 못하게 지원서를 잠금
        Application application = applicationRepository.findForUpdate(slot.applicationId())
                .orElseThrow(InterviewService::applicationNotFound);
        requireApplicant(application, userId);
        List<Slot> slots = interviewSlotRepository.findByApplication(application.applicationId());
        if (slots.stream().anyMatch(found -> SELECTED.equals(found.status()))) {
            throw new BusinessException(ErrorCode.MATCH_409_SLOT_ALREADY_TAKEN);
        }
        Slot current = slots.stream().filter(found -> found.slotId().equals(slotId)).findFirst().orElse(slot);
        if (!OPEN.equals(current.status()) || !current.startAt().toInstant().isAfter(Instant.now())) {
            throw new BusinessException(ErrorCode.MATCH_410_SLOT_EXPIRED);
        }
        if (!OPENABLE.contains(application.status())) {
            throw new BusinessException(ErrorCode.MATCH_409_INVALID_STAGE, "면접을 볼 수 없는 단계입니다.");
        }

        interviewSlotRepository.select(application.applicationId(), slotId);
        if (!"INTERVIEW".equals(application.status())) {
            applicationRepository.updateStatus(application.applicationId(), "INTERVIEW", null);
        }
        Long ownerId = applicationRepository.ownerId(application.teamId()).orElse(null);
        String name = (String) application.snapshot().get("name");
        Long eventId = null;
        if (current.projectId() != null && ownerId != null) {
            ZonedDateTime start = current.startAt().atZoneSameInstant(KstTime.ZONE);
            ZonedDateTime end = start.plusMinutes(current.durationMin());
            eventId = interviewSlotRepository.insertEvent(current.projectId(), ownerId,
                    "면접 · %s (%s)".formatted(name, application.role()), start.toLocalDate(), start.toLocalTime(),
                    end.toLocalDate(), end.toLocalTime(),
                    ("ONLINE".equals(current.mode()) ? "화상 " : "대면 ") + current.location(), slotId);
        }
        if (ownerId != null) {
            notificationRepository.save(ownerId, application.teamId(), "INTERVIEW_SELECTED", Map.of(
                    "applicationId", application.applicationId(), "postId", application.postId(), "name", name,
                    "role", application.role(), "startAt", current.startAt().toString()));
        }
        return new InterviewSelectResponse(slotId, SELECTED, eventId);
    }

    private static void requireApplicant(Application application, Long userId) {
        if (!application.applicantId().equals(userId)) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "본인 지원서만 볼 수 있습니다.");
        }
    }

    private static BusinessException applicationNotFound() {
        return new BusinessException(ErrorCode.MATCH_404_APPLICATION_NOT_FOUND);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
