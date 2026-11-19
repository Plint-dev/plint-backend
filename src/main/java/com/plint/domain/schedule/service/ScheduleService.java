package com.plint.domain.schedule.service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.schedule.dto.CalendarResponse;
import com.plint.domain.schedule.dto.EventIdResponse;
import com.plint.domain.schedule.dto.EventRequest;
import com.plint.domain.schedule.repository.ScheduleRepository;
import com.plint.domain.schedule.repository.ScheduleRepository.Event;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 일정 캘린더 (CAL-01 ~ 04). 헤더에서 고른 프로젝트 기준. 보기 · 추가는 프로젝트 팀 멤버 누구나,
 * 고치기 · 지우기는 만든 사람만. 면접 자동 일정은 팀원 모집에서만 바꿈
 */
@Service
@RequiredArgsConstructor
public class ScheduleService {

    static final int MAX_MONTHS = 6;
    private static final Set<String> VISIBILITIES = Set.of("TEAM", "PERSONAL");
    private static final int TITLE_LIMIT = 100;
    private static final int MEMO_LIMIT = 2000;
    private static final int LOCATION_LIMIT = 100;

    private final ScheduleRepository scheduleRepository;
    private final TeamPermission teamPermission;

    @Transactional(readOnly = true)
    public CalendarResponse calendar(Long userId, Long projectId, LocalDate from, LocalDate to, boolean myTasksOnly) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        if (from == null || to == null || to.isBefore(from)) {
            throw invalid("보이는 기간(from · to)을 바르게 보내 주세요.");
        }
        if (to.isAfter(from.plusMonths(MAX_MONTHS))) {
            throw new BusinessException(ErrorCode.SCHEDULE_400_RANGE_TOO_LONG);
        }
        boolean developer = membership.jobs().stream().anyMatch(Job::isDeveloper);
        return new CalendarResponse(
                scheduleRepository.events(projectId, userId, from, to),
                scheduleRepository.versions(projectId, from, to),
                scheduleRepository.decisions(projectId, userId, from, to),
                developer ? scheduleRepository.tasks(projectId, userId, from, to, myTasksOnly) : List.of());
    }

    @Transactional
    public EventIdResponse create(Long userId, Long projectId, EventRequest request) {
        teamPermission.requireProjectMember(userId, projectId);
        if (request == null) {
            throw invalid("일정 내용을 보내 주세요.");
        }
        Event event = validate(new Event(null, projectId, userId, trim(request.title()), request.visibility(),
                request.startDate(), request.endDate(), request.startTime(), request.endTime(), memo(request.memo()),
                memo(request.location()), null));
        return new EventIdResponse(scheduleRepository.insert(projectId, userId, event));
    }

    @Transactional
    public EventIdResponse update(Long userId, Long eventId, EventRequest request) {
        Event current = editable(userId, eventId, "내가 만든 일정만 고칠 수 있습니다.");
        if (request == null) {
            throw invalid("바꿀 칸을 보내 주세요.");
        }
        boolean clearTime = Boolean.TRUE.equals(request.clearTime());
        Event event = validate(new Event(eventId, current.projectId(), current.ownerId(),
                request.title() != null ? trim(request.title()) : current.title(),
                request.visibility() != null ? request.visibility() : current.visibility(),
                request.startDate() != null ? request.startDate() : current.startDate(),
                request.endDate() != null ? request.endDate() : current.endDate(),
                clearTime ? null : request.startTime() != null ? request.startTime() : current.startTime(),
                clearTime ? null : request.endTime() != null ? request.endTime() : current.endTime(),
                request.memo() != null ? memo(request.memo()) : current.memo(),
                request.location() != null ? memo(request.location()) : current.location(),
                null));
        scheduleRepository.update(event);
        return new EventIdResponse(eventId);
    }

    @Transactional
    public void delete(Long userId, Long eventId) {
        editable(userId, eventId, "내가 만든 일정만 지울 수 있습니다.");
        scheduleRepository.delete(eventId);
    }

    // 팀 멤버이고 만든 사람이며 면접 자동 일정이 아닐 때만
    private Event editable(Long userId, Long eventId, String forbiddenMessage) {
        Event event = scheduleRepository.find(eventId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SCHEDULE_404_EVENT_NOT_FOUND));
        boolean mine = event.ownerId().equals(userId);
        // 남의 개인 일정은 팀 밖 사람에게도 있는지 알리지 않음 (멤버 확인보다 먼저)
        if (!mine && "PERSONAL".equals(event.visibility())) {
            throw new BusinessException(ErrorCode.SCHEDULE_404_EVENT_NOT_FOUND);
        }
        teamPermission.requireProjectMember(userId, event.projectId());
        if (!mine) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, forbiddenMessage);
        }
        if (event.interviewSlotId() != null) {
            throw new BusinessException(ErrorCode.SCHEDULE_409_INTERVIEW_EVENT);
        }
        return event;
    }

    private static Event validate(Event event) {
        if (event.title() == null || event.title().isEmpty() || event.title().length() > TITLE_LIMIT) {
            throw invalid("제목을 1 ~ %d자로 입력해 주세요.".formatted(TITLE_LIMIT));
        }
        if (event.visibility() == null || !VISIBILITIES.contains(event.visibility())) {
            throw invalid("visibility는 TEAM / PERSONAL 중에서 보내 주세요.");
        }
        if (event.startDate() == null || event.endDate() == null) {
            throw invalid("시작 · 끝 날짜를 보내 주세요.");
        }
        if (event.endDate().isBefore(event.startDate())) {
            throw invalid("끝나는 날짜는 시작 날짜보다 빠를 수 없습니다.");
        }
        if ((event.startTime() == null) != (event.endTime() == null)) {
            throw invalid("시작 · 끝 시간을 둘 다 보내거나 둘 다 비워 주세요. (비우면 종일 일정)");
        }
        if (event.startTime() != null) {
            if (!fiveMinutes(event.startTime()) || !fiveMinutes(event.endTime())) {
                throw invalid("시간은 5분 단위로 입력해 주세요.");
            }
            if (event.startDate().equals(event.endDate()) && event.endTime().isBefore(event.startTime())) {
                throw invalid("끝나는 시간은 시작 시간보다 빠를 수 없습니다.");
            }
        }
        if (event.memo() != null && event.memo().length() > MEMO_LIMIT) {
            throw invalid("메모는 %d자까지 쓸 수 있습니다.".formatted(MEMO_LIMIT));
        }
        if (event.location() != null && event.location().length() > LOCATION_LIMIT) {
            throw invalid("장소는 %d자까지 쓸 수 있습니다.".formatted(LOCATION_LIMIT));
        }
        return event;
    }

    private static boolean fiveMinutes(LocalTime time) {
        return time.getMinute() % 5 == 0 && time.getSecond() == 0 && time.getNano() == 0;
    }

    private static String memo(String memo) {
        return memo == null || memo.isBlank() ? null : memo.strip();
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
