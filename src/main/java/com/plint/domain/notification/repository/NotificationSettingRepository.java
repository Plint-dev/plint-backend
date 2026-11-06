package com.plint.domain.notification.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Time;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 팀 알림 설정: 종류별 방식(notification_settings) · 요약 시간 · 방해 금지 시간(teams)
 */
@Repository
@RequiredArgsConstructor
public class NotificationSettingRepository {

    private final JdbcClient jdbcClient;

    /**
     * @param digestTimes 저장한 적 없으면 빈 목록
     * @param dndStart    꺼져 있으면 null
     */
    public record TeamTimes(List<LocalTime> digestTimes, LocalTime dndStart, LocalTime dndEnd) {
    }

    /**
     * 저장한 종류만 (나머지는 기본값)
     */
    public Map<String, String> modes(Long teamId) {
        Map<String, String> modes = new HashMap<>();
        jdbcClient.sql("SELECT type, mode FROM notification_settings WHERE team_id = :teamId")
                .param("teamId", teamId)
                .query((rs, rowNum) -> modes.put(rs.getString("type"), rs.getString("mode")))
                .list();
        return modes;
    }

    public TeamTimes times(Long teamId) {
        return jdbcClient.sql("SELECT digest_times, dnd_start, dnd_end FROM teams WHERE team_id = :teamId")
                .param("teamId", teamId)
                .query((rs, rowNum) -> new TeamTimes(times(rs.getArray("digest_times")), time(rs.getTime("dnd_start")),
                        time(rs.getTime("dnd_end"))))
                .single();
    }

    public void saveMode(Long teamId, String type, String mode) {
        jdbcClient.sql("""
                        INSERT INTO notification_settings (team_id, type, mode) VALUES (:teamId, :type, :mode)
                        ON CONFLICT (team_id, type) DO UPDATE SET mode = EXCLUDED.mode
                        """)
                .param("teamId", teamId)
                .param("type", type)
                .param("mode", mode)
                .update();
    }

    /**
     * @param digestTimes HH:mm
     */
    public void saveTimes(Long teamId, List<String> digestTimes, LocalTime dndStart, LocalTime dndEnd) {
        jdbcClient.sql("""
                        UPDATE teams SET digest_times = CAST(:digestTimes AS time[]), dnd_start = :dndStart, dnd_end = :dndEnd
                        WHERE team_id = :teamId
                        """)
                .param("digestTimes", digestTimes.toArray(String[]::new))
                .param("dndStart", dndStart)
                .param("dndEnd", dndEnd)
                .param("teamId", teamId)
                .update();
    }

    private static List<LocalTime> times(Array array) throws SQLException {
        List<LocalTime> times = new ArrayList<>();
        if (array != null) {
            for (Object value : (Object[]) array.getArray()) {
                times.add(((Time) value).toLocalTime());
            }
        }
        return times;
    }

    private static LocalTime time(Time time) {
        return time == null ? null : time.toLocalTime();
    }
}
