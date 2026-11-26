package com.plint.domain.schedule.dto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * 캘린더 (CAL-01). 보이는 기간에 걸친 일정 · 기획서 버전 · 결정 · 태스크
 *
 * @param tasks 개발 직무(FRONTEND · BACKEND)에게만, 아니면 빈 배열
 */
public record CalendarResponse(List<Event> events, List<Version> versions, List<Decision> decisions, List<Task> tasks) {

    /**
     * @param visibility TEAM / PERSONAL (개인 일정은 만든 사람에게만 보임)
     * @param startTime  종일 일정이면 null
     * @param interview  면접 자동 일정인지 (팀원 모집에서만 바꿀 수 있음)
     * @param location   장소 (없으면 null)
     * @param mine       내가 만든 일정인지 (고치기 · 지우기 가능)
     * @param ownerName  일정을 추가한 사람 이름 (팀 일정을 누가 올렸는지 모두가 보게)
     */
    public record Event(Long eventId, String title, String visibility, LocalDate startDate, LocalDate endDate,
                        @JsonFormat(pattern = "HH:mm") LocalTime startTime,
                        @JsonFormat(pattern = "HH:mm") LocalTime endTime, String memo, String location,
                        boolean interview, boolean mine, String ownerName) {
    }

    /**
     * @param changeCount 바로 앞 READY 버전보다 바뀐(수정 · 추가 · 삭제) 요구사항 수 (첫 버전은 0)
     */
    public record Version(LocalDate date, String version, Long versionId, int changeCount) {
    }

    /**
     * @param kind DEADLINE(결정 기한, 내가 담당인 결정 전 이슈만)
     */
    public record Decision(LocalDate date, String label, String kind, Long issueId) {
    }

    /**
     * @param blocked 연결 요구사항에 결정 대기 이슈가 있어 시작할 수 없음 (캘린더에 잠긴 태스크로)
     */
    public record Task(Long taskId, String label, String title, LocalDate startDate, LocalDate endDate, boolean mine,
                       boolean blocked) {
    }
}
