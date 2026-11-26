package com.plint.domain.schedule.repository;

import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.schedule.dto.CalendarResponse;

/**
 * 일정 · 캘린더에 함께 보이는 버전 · 결정 · 태스크
 */
@Repository
@RequiredArgsConstructor
public class ScheduleRepository {

    private final JdbcClient jdbcClient;

    public record Event(Long eventId, Long projectId, Long ownerId, String title, String visibility, LocalDate startDate,
                        LocalDate endDate, LocalTime startTime, LocalTime endTime, String memo, String location,
                        Long interviewSlotId) {
    }

    /**
     * 기간에 걸친 일정 중 팀 일정과 내 개인 일정 (날짜 · 시간 순)
     */
    public List<CalendarResponse.Event> events(Long projectId, Long userId, LocalDate from, LocalDate to) {
        return jdbcClient.sql("""
                        SELECT e.event_id, e.owner_id, e.title, e.visibility, e.start_date, e.end_date, e.start_time,
                               e.end_time, e.memo, e.location, e.interview_slot_id, u.name AS owner_name
                        FROM events e
                        JOIN users u ON u.user_id = e.owner_id
                        WHERE e.project_id = :projectId AND e.start_date <= :to AND e.end_date >= :from
                          AND (e.visibility = 'TEAM' OR e.owner_id = :userId)
                        ORDER BY e.start_date, e.start_time NULLS FIRST, e.event_id
                        """)
                .param("projectId", projectId)
                .param("userId", userId)
                .param("from", from)
                .param("to", to)
                .query((rs, rowNum) -> new CalendarResponse.Event(rs.getLong("event_id"), rs.getString("title"),
                        rs.getString("visibility"), rs.getDate("start_date").toLocalDate(),
                        rs.getDate("end_date").toLocalDate(), time(rs.getTime("start_time")), time(rs.getTime("end_time")),
                        rs.getString("memo"), rs.getString("location"), rs.getObject("interview_slot_id") != null,
                        rs.getLong("owner_id") == userId, rs.getString("owner_name")))
                .list();
    }

    /**
     * 기간 안에 나온 기획서 버전(분석이 끝난 READY만)과 바로 앞 READY 버전보다 바뀐(수정 · 추가 · 삭제) 요구사항 수.
     * 첫 버전은 0. 날짜는 한국 시간
     */
    public List<CalendarResponse.Version> versions(Long projectId, LocalDate from, LocalDate to) {
        return jdbcClient.sql("""
                        SELECT v.document_version_id, v.major, v.minor,
                               (v.created_at AT TIME ZONE 'Asia/Seoul')::date AS day,
                               COALESCE((SELECT COUNT(*)
                                         FROM (SELECT requirement_id, text FROM requirement_revisions
                                               WHERE document_version_id = v.document_version_id) cur
                                         FULL JOIN (SELECT requirement_id, text FROM requirement_revisions
                                                    WHERE document_version_id = prev.document_version_id) old
                                           ON old.requirement_id = cur.requirement_id
                                         WHERE cur.text IS DISTINCT FROM old.text
                                           AND prev.document_version_id IS NOT NULL), 0) AS change_count
                        FROM document_versions v
                        LEFT JOIN LATERAL (
                            SELECT p.document_version_id FROM document_versions p
                            WHERE p.project_id = v.project_id AND p.status = 'READY'
                              AND (p.major, p.minor) < (v.major, v.minor)
                            ORDER BY p.major DESC, p.minor DESC LIMIT 1) prev ON true
                        WHERE v.project_id = :projectId AND v.status = 'READY'
                          AND (v.created_at AT TIME ZONE 'Asia/Seoul')::date BETWEEN :from AND :to
                        ORDER BY v.major, v.minor
                        """)
                .param("projectId", projectId)
                .param("from", from)
                .param("to", to)
                .query((rs, rowNum) -> {
                    int minor = rs.getInt("minor");
                    String label = minor == 0 ? "v" + rs.getInt("major") : "v" + rs.getInt("major") + "." + minor;
                    return new CalendarResponse.Version(rs.getDate("day").toLocalDate(), label,
                            rs.getLong("document_version_id"), rs.getInt("change_count"));
                })
                .list();
    }

    /**
     * 내가 담당인, 아직 결정 전인 이슈의 결정 기한(DEADLINE). 결정된 날은 캘린더에 보이지 않음 (이슈 화면에서 봄)
     */
    public List<CalendarResponse.Decision> decisions(Long projectId, Long userId, LocalDate from, LocalDate to) {
        return jdbcClient.sql("""
                        SELECT i.deadline AS day, i.issue_no, 'DEADLINE' AS kind, i.issue_id
                        FROM issues i
                        WHERE i.project_id = :projectId AND i.assignee_id = :userId
                          AND i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')
                          AND i.deadline BETWEEN :from AND :to
                        ORDER BY day, issue_no
                        """)
                .param("projectId", projectId)
                .param("userId", userId)
                .param("from", from)
                .param("to", to)
                .query((rs, rowNum) -> new CalendarResponse.Decision(rs.getDate("day").toLocalDate(),
                        "I-%02d".formatted(rs.getInt("issue_no")), rs.getString("kind"), rs.getLong("issue_id")))
                .list();
    }

    /**
     * 기간에 걸친 태스크 (취소 · 날짜 없는 태스크 제외). blocked: 연결 요구사항에 결정 대기 이슈가 있음 (태스크 목록과 같은 기준)
     */
    public List<CalendarResponse.Task> tasks(Long projectId, Long userId, LocalDate from, LocalDate to,
                                             boolean mineOnly) {
        return jdbcClient.sql("""
                        SELECT t.task_id, t.task_no, t.sub_no, t.title, t.start_date, t.end_date, t.assignee_id,
                               EXISTS (SELECT 1 FROM issue_requirements ir JOIN issues i ON i.issue_id = ir.issue_id
                                       WHERE ir.requirement_id = t.requirement_id
                                         AND i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')) AS blocked
                        FROM tasks t
                        WHERE t.project_id = :projectId AND t.status <> 'CANCELED'
                          AND t.start_date IS NOT NULL AND t.end_date IS NOT NULL
                          AND t.start_date <= :to AND t.end_date >= :from
                          AND (NOT :mineOnly OR t.assignee_id = :userId)
                        ORDER BY t.start_date, t.task_no, t.sub_no NULLS FIRST
                        """)
                .param("projectId", projectId)
                .param("from", from)
                .param("to", to)
                .param("mineOnly", mineOnly)
                .param("userId", userId)
                .query((rs, rowNum) -> {
                    Integer sub = (Integer) rs.getObject("sub_no");
                    String label = "T-%02d".formatted(rs.getInt("task_no")) + (sub == null ? "" : "-" + sub);
                    Long assignee = (Long) rs.getObject("assignee_id");
                    return new CalendarResponse.Task(rs.getLong("task_id"), label, rs.getString("title"),
                            rs.getDate("start_date").toLocalDate(), rs.getDate("end_date").toLocalDate(),
                            userId.equals(assignee), rs.getBoolean("blocked"));
                })
                .list();
    }

    public Optional<Event> find(Long eventId) {
        return jdbcClient.sql("SELECT * FROM events WHERE event_id = :id")
                .param("id", eventId)
                .query((rs, rowNum) -> new Event(rs.getLong("event_id"), rs.getLong("project_id"), rs.getLong("owner_id"),
                        rs.getString("title"), rs.getString("visibility"), rs.getDate("start_date").toLocalDate(),
                        rs.getDate("end_date").toLocalDate(), time(rs.getTime("start_time")), time(rs.getTime("end_time")),
                        rs.getString("memo"), rs.getString("location"), (Long) rs.getObject("interview_slot_id")))
                .optional();
    }

    public Long insert(Long projectId, Long ownerId, Event event) {
        return jdbcClient.sql("""
                        INSERT INTO events (project_id, owner_id, title, visibility, start_date, end_date, start_time,
                                            end_time, memo, location, created_at)
                        VALUES (:projectId, :ownerId, :title, :visibility, :startDate, :endDate, :startTime, :endTime,
                                :memo, :location, now())
                        RETURNING event_id
                        """)
                .param("projectId", projectId)
                .param("ownerId", ownerId)
                .param("title", event.title())
                .param("visibility", event.visibility())
                .param("startDate", event.startDate())
                .param("endDate", event.endDate())
                .param("startTime", event.startTime())
                .param("endTime", event.endTime())
                .param("memo", event.memo())
                .param("location", event.location())
                .query(Long.class)
                .single();
    }

    public void update(Event event) {
        jdbcClient.sql("""
                        UPDATE events SET title = :title, visibility = :visibility, start_date = :startDate,
                                          end_date = :endDate, start_time = :startTime, end_time = :endTime, memo = :memo,
                                          location = :location
                        WHERE event_id = :id
                        """)
                .param("title", event.title())
                .param("visibility", event.visibility())
                .param("startDate", event.startDate())
                .param("endDate", event.endDate())
                .param("startTime", event.startTime())
                .param("endTime", event.endTime())
                .param("memo", event.memo())
                .param("location", event.location())
                .param("id", event.eventId())
                .update();
    }

    public void delete(Long eventId) {
        jdbcClient.sql("DELETE FROM events WHERE event_id = :id").param("id", eventId).update();
    }

    private static LocalTime time(Time time) {
        return time == null ? null : time.toLocalTime();
    }
}
