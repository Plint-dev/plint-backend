package com.plint.domain.schedule.dto;

import java.time.LocalDate;
import java.time.LocalTime;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * 일정 추가 (CAL-02) · 수정 (CAL-03). 수정은 보낸 칸만 바뀜 (시간 · 메모 · 장소를 지우려면 clearTime · 빈 값)
 *
 * @param visibility TEAM / PERSONAL
 * @param startTime  HH:mm, 5분 단위. 시작 · 끝 시간을 둘 다 비우면 종일 일정
 * @param location   장소 (선택, 100자까지)
 * @param clearTime  수정에서만: true면 시간을 지워 종일 일정으로
 */
public record EventRequest(
        String title,
        String visibility,
        LocalDate startDate,
        LocalDate endDate,
        @JsonFormat(pattern = "HH:mm") LocalTime startTime,
        @JsonFormat(pattern = "HH:mm") LocalTime endTime,
        String memo,
        String location,
        Boolean clearTime
) {
}
