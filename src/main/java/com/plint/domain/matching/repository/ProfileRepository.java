package com.plint.domain.matching.repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.matching.dto.ApplicantProfileResponse;
import com.plint.domain.matching.dto.ProfileRequest;
import com.plint.domain.matching.dto.ProfileResponse;

/**
 * 팀 찾기 지원용 프로필 (applicant_profiles, 사람마다 여러 개 · 기본 하나). 이름 · 이메일 · GitHub 연결은 users
 */
@Repository
@RequiredArgsConstructor
public class ProfileRepository {

    private final JdbcClient jdbcClient;

    private static final String PROFILE_COLUMNS = """
            p.profile_id, p.title, p.is_default, p.roles, p.skills, p.available_hours, p.work_type, p.portfolio_url,
            CASE WHEN u.github_connected THEN u.github_url ELSE p.github_url END AS github_url, p.updated_at""";

    /**
     * 기본 프로필 + 계정 정보 (MAT-07 · 지원). 프로필이 없으면 exists false
     */
    public Optional<ProfileResponse> find(Long userId) {
        return find(userId, null);
    }

    /**
     * @param profileId null이면 기본 프로필
     */
    public Optional<ProfileResponse> find(Long userId, Long profileId) {
        return jdbcClient.sql("""
                        SELECT u.name, u.email, u.github_login, u.github_connected, p.profile_id, p.roles, p.skills,
                               p.available_hours, p.work_type, p.portfolio_url,
                               CASE WHEN u.github_connected THEN u.github_url ELSE p.github_url END AS github_url
                        FROM users u
                        LEFT JOIN applicant_profiles p ON p.user_id = u.user_id
                             AND (CASE WHEN CAST(:profileId AS BIGINT) IS NULL THEN p.is_default
                                       ELSE p.profile_id = :profileId END)
                        WHERE u.user_id = :userId
                        """)
                .param("userId", userId)
                .param("profileId", profileId)
                .query((rs, rowNum) -> new ProfileResponse(rs.getObject("profile_id") != null, rs.getString("name"),
                        rs.getString("email"), strings(rs.getArray("roles")), strings(rs.getArray("skills")),
                        rs.getString("available_hours"), rs.getString("work_type"), rs.getString("portfolio_url"),
                        rs.getString("github_url"), rs.getString("github_login"), rs.getBoolean("github_connected")))
                .optional();
    }

    /**
     * 기본 프로필 먼저, 그다음 최근에 고친 순
     */
    public List<ApplicantProfileResponse> list(Long userId) {
        return jdbcClient.sql("""
                        SELECT %s FROM applicant_profiles p JOIN users u ON u.user_id = p.user_id
                        WHERE p.user_id = :userId ORDER BY p.is_default DESC, p.updated_at DESC, p.profile_id DESC
                        """.formatted(PROFILE_COLUMNS))
                .param("userId", userId)
                .query(ProfileRepository::profile)
                .list();
    }

    public Optional<ApplicantProfileResponse> findOwned(Long userId, Long profileId) {
        return jdbcClient.sql("""
                        SELECT %s FROM applicant_profiles p JOIN users u ON u.user_id = p.user_id
                        WHERE p.user_id = :userId AND p.profile_id = :profileId
                        """.formatted(PROFILE_COLUMNS))
                .param("userId", userId)
                .param("profileId", profileId)
                .query(ProfileRepository::profile)
                .optional();
    }

    public int count(Long userId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM applicant_profiles WHERE user_id = :userId")
                .param("userId", userId)
                .query(Integer.class)
                .single();
    }

    public Long insert(Long userId, String title, ProfileRequest profile, boolean isDefault) {
        return jdbcClient.sql("""
                        INSERT INTO applicant_profiles (user_id, title, roles, skills, available_hours, work_type,
                                                        portfolio_url, github_url, is_default, created_at, updated_at)
                        VALUES (:userId, :title, :roles, :skills, :availableHours, :workType, :portfolioUrl, :githubUrl,
                                :isDefault, now(), now())
                        RETURNING profile_id
                        """)
                .param("userId", userId)
                .param("title", title)
                .param("roles", profile.roles().toArray(String[]::new))
                .param("skills", profile.skills().toArray(String[]::new))
                .param("availableHours", profile.availableHours())
                .param("workType", profile.workType())
                .param("portfolioUrl", profile.portfolioUrl())
                .param("githubUrl", profile.githubUrl())
                .param("isDefault", isDefault)
                .query(Long.class)
                .single();
    }

    /**
     * @param title null이면 그대로
     */
    public void update(Long profileId, String title, ProfileRequest profile) {
        jdbcClient.sql("""
                        UPDATE applicant_profiles SET title = COALESCE(:title, title), roles = :roles, skills = :skills,
                                                      available_hours = :availableHours, work_type = :workType,
                                                      portfolio_url = :portfolioUrl, github_url = :githubUrl,
                                                      updated_at = now()
                        WHERE profile_id = :profileId
                        """)
                .param("profileId", profileId)
                .param("title", title)
                .param("roles", profile.roles().toArray(String[]::new))
                .param("skills", profile.skills().toArray(String[]::new))
                .param("availableHours", profile.availableHours())
                .param("workType", profile.workType())
                .param("portfolioUrl", profile.portfolioUrl())
                .param("githubUrl", profile.githubUrl())
                .update();
    }

    public void delete(Long profileId) {
        jdbcClient.sql("DELETE FROM applicant_profiles WHERE profile_id = :profileId")
                .param("profileId", profileId)
                .update();
    }

    /**
     * 기본을 하나로 (먼저 지금 기본을 풀어 유일 인덱스에 걸리지 않게)
     */
    public void makeDefault(Long userId, Long profileId) {
        jdbcClient.sql("UPDATE applicant_profiles SET is_default = false WHERE user_id = :userId AND is_default")
                .param("userId", userId)
                .update();
        jdbcClient.sql("UPDATE applicant_profiles SET is_default = true WHERE profile_id = :profileId")
                .param("profileId", profileId)
                .update();
    }

    /**
     * 가장 최근에 고친 프로필 (기본을 지웠을 때 다음 기본)
     */
    public Optional<Long> latest(Long userId) {
        return jdbcClient.sql("""
                        SELECT profile_id FROM applicant_profiles WHERE user_id = :userId
                        ORDER BY updated_at DESC, profile_id DESC LIMIT 1
                        """)
                .param("userId", userId)
                .query(Long.class)
                .optional();
    }

    private static ApplicantProfileResponse profile(ResultSet rs, int rowNum) throws SQLException {
        return new ApplicantProfileResponse(rs.getLong("profile_id"), rs.getString("title"), rs.getBoolean("is_default"),
                strings(rs.getArray("roles")), strings(rs.getArray("skills")), rs.getString("available_hours"),
                rs.getString("work_type"), rs.getString("portfolio_url"), rs.getString("github_url"),
                rs.getObject("updated_at", OffsetDateTime.class));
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
