package com.plint.domain.matching.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 면접 시간 · 면접 일정
 */
@Repository
@RequiredArgsConstructor
public class InterviewSlotRepository {

    private final JdbcClient jdbcClient;

    /**
     * @param projectId 면접 시간을 연 프로젝트 (일정을 만들 곳)
     */
    public record Slot(Long slotId, Long applicationId, Long projectId, OffsetDateTime startAt, int durationMin,
                       String mode, String location, String status) {
    }

    public Long insert(Long applicationId, Long projectId, OffsetDateTime startAt, int durationMin, String mode,
                       String location) {
        return jdbcClient.sql("""
                        INSERT INTO interview_slots (application_id, project_id, start_at, duration_min, mode, location, status)
                        VALUES (:applicationId, :projectId, :startAt, :durationMin, :mode, :location, 'OPEN')
                        RETURNING interview_slot_id
                        """)
                .param("applicationId", applicationId)
                .param("projectId", projectId)
                .param("startAt", startAt)
                .param("durationMin", durationMin)
                .param("mode", mode)
                .param("location", location)
                .query(Long.class)
                .single();
    }

    public List<Slot> findByApplication(Long applicationId) {
        return jdbcClient.sql("""
                        SELECT interview_slot_id, application_id, project_id, start_at, duration_min, mode, location, status
                        FROM interview_slots WHERE application_id = :id ORDER BY start_at, interview_slot_id
                        """)
                .param("id", applicationId)
                .query((rs, rowNum) -> slot(rs))
                .list();
    }

    public Optional<Slot> find(Long slotId) {
        return jdbcClient.sql("""
                        SELECT interview_slot_id, application_id, project_id, start_at, duration_min, mode, location, status
                        FROM interview_slots WHERE interview_slot_id = :id
                        """)
                .param("id", slotId)
                .query((rs, rowNum) -> slot(rs))
                .optional();
    }

    /**
     * 고른 시간은 SELECTED, 같은 지원서의 나머지 열린 시간은 EXPIRED
     */
    public void select(Long applicationId, Long slotId) {
        jdbcClient.sql("""
                        UPDATE interview_slots
                        SET status = CASE WHEN interview_slot_id = :slotId THEN 'SELECTED' ELSE 'EXPIRED' END
                        WHERE application_id = :applicationId AND status = 'OPEN'
                        """)
                .param("slotId", slotId)
                .param("applicationId", applicationId)
                .update();
    }

    /**
     * 프로젝트 팀 일정(TEAM 공개, 시간이 있는 일정) 중 [start, end)와 겹치는 첫 일정 제목. 시각은 한국 시간
     */
    public Optional<String> conflict(Long projectId, LocalDateTime start, LocalDateTime end) {
        return jdbcClient.sql("""
                        SELECT title FROM events
                        WHERE project_id = :projectId AND visibility = 'TEAM'
                          AND start_time IS NOT NULL AND end_time IS NOT NULL
                          AND (start_date + start_time) < :end AND (end_date + end_time) > :start
                        ORDER BY start_date, start_time LIMIT 1
                        """)
                .param("projectId", projectId)
                .param("start", start)
                .param("end", end)
                .query(String.class)
                .optional();
    }

    public Long insertEvent(Long projectId, Long ownerId, String title, LocalDate startDate, LocalTime startTime,
                            LocalDate endDate, LocalTime endTime, String memo, Long slotId) {
        return jdbcClient.sql("""
                        INSERT INTO events (project_id, owner_id, title, visibility, start_date, end_date, start_time,
                                            end_time, memo, interview_slot_id, created_at)
                        VALUES (:projectId, :ownerId, :title, 'TEAM', :startDate, :endDate, :startTime, :endTime, :memo,
                                :slotId, now())
                        RETURNING event_id
                        """)
                .param("projectId", projectId)
                .param("ownerId", ownerId)
                .param("title", title)
                .param("startDate", startDate)
                .param("endDate", endDate)
                .param("startTime", startTime)
                .param("endTime", endTime)
                .param("memo", memo)
                .param("slotId", slotId)
                .query(Long.class)
                .single();
    }

    /**
     * 프로젝트가 이 팀의 것인지
     */
    public boolean projectInTeam(Long projectId, Long teamId) {
        return !jdbcClient.sql("SELECT 1 FROM projects WHERE project_id = :projectId AND team_id = :teamId")
                .param("projectId", projectId)
                .param("teamId", teamId)
                .query(Integer.class)
                .list().isEmpty();
    }

    private static Slot slot(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Slot(rs.getLong("interview_slot_id"), rs.getLong("application_id"),
                rs.getObject("project_id", Long.class), ApplicationRepository.kst(rs.getObject("start_at", OffsetDateTime.class)),
                rs.getInt("duration_min"), rs.getString("mode"), rs.getString("location"), rs.getString("status"));
    }
}
