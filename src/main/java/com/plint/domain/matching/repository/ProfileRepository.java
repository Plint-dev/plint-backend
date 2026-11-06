package com.plint.domain.matching.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.matching.dto.ProfileRequest;
import com.plint.domain.matching.dto.ProfileResponse;

/**
 * 팀 찾기 프로필 (users 테이블의 프로필 칸)
 */
@Repository
@RequiredArgsConstructor
public class ProfileRepository {

    private final JdbcClient jdbcClient;

    public Optional<ProfileResponse> find(Long userId) {
        return jdbcClient.sql("""
                        SELECT name, email, roles, skills, available_hours, work_type, portfolio_url, github_url,
                               github_login, github_connected
                        FROM users WHERE user_id = :userId
                        """)
                .param("userId", userId)
                .query((rs, rowNum) -> {
                    List<String> roles = strings(rs.getArray("roles"));
                    return new ProfileResponse(!roles.isEmpty(), rs.getString("name"), rs.getString("email"), roles,
                            strings(rs.getArray("skills")), rs.getString("available_hours"), rs.getString("work_type"),
                            rs.getString("portfolio_url"), rs.getString("github_url"), rs.getString("github_login"),
                            rs.getBoolean("github_connected"));
                })
                .optional();
    }

    /**
     * GitHub을 연결했으면 github_url은 그대로 둠
     */
    public void save(Long userId, ProfileRequest profile) {
        jdbcClient.sql("""
                        UPDATE users SET roles = :roles, skills = :skills, available_hours = :availableHours,
                                         work_type = :workType, portfolio_url = :portfolioUrl,
                                         github_url = CASE WHEN github_connected THEN github_url ELSE :githubUrl END,
                                         updated_at = now()
                        WHERE user_id = :userId
                        """)
                .param("roles", profile.roles().toArray(String[]::new))
                .param("skills", profile.skills().toArray(String[]::new))
                .param("availableHours", profile.availableHours())
                .param("workType", profile.workType())
                .param("portfolioUrl", profile.portfolioUrl())
                .param("githubUrl", profile.githubUrl())
                .param("userId", userId)
                .update();
    }

    public void connectGithub(Long userId, String login, String url) {
        jdbcClient.sql("""
                        UPDATE users SET github_login = :login, github_url = :url, github_connected = true,
                                         updated_at = now()
                        WHERE user_id = :userId
                        """)
                .param("login", login)
                .param("url", url)
                .param("userId", userId)
                .update();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
