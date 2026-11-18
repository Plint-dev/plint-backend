package com.plint.domain.matching.repository;

import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.matching.dto.PostRole;
import com.plint.domain.matching.service.JobPostMatch.Profile;

/**
 * 모집 공고 · 모집 역할 읽기 · 쓰기
 */
@Repository
@RequiredArgsConstructor
public class JobPostRepository {

    private static final String SELECT_POST = """
            SELECT p.job_post_id, p.team_id, t.name AS team_name, p.intro, p.stage, p.period_start, p.period_end,
                   p.hours_per_week, p.work_type, p.skills, p.questions::text AS questions, p.has_interview,
                   p.deadline, p.status, p.created_at
            FROM job_posts p JOIN teams t ON t.team_id = p.team_id
            """;

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    /**
     * 공고 칸 (임시 저장이면 빈 칸이 있을 수 있음)
     */
    public record Fields(String intro, String stage, LocalDate periodStart, LocalDate periodEnd, Integer hoursPerWeek,
                         String workType, List<String> skills, List<String> questions, boolean hasInterview,
                         LocalDate deadline) {
    }

    public record Post(Long postId, Long teamId, String teamName, Fields fields, String status,
                       LocalDateTime createdAt, List<PostRole> roles) {
    }

    public Long insert(Long teamId, Fields fields, String status) {
        return jdbcClient.sql("""
                        INSERT INTO job_posts (team_id, intro, stage, period_start, period_end, hours_per_week,
                                               work_type, skills, questions, has_interview, deadline, status, created_at)
                        VALUES (:teamId, :intro, :stage, :periodStart, :periodEnd, :hoursPerWeek, :workType, :skills,
                                CAST(:questions AS jsonb), :hasInterview, :deadline, :status, now())
                        RETURNING job_post_id
                        """)
                .param("teamId", teamId)
                .params(params(fields, status))
                .query(Long.class)
                .single();
    }

    public void update(Long postId, Fields fields, String status) {
        jdbcClient.sql("""
                        UPDATE job_posts SET intro = :intro, stage = :stage, period_start = :periodStart,
                                             period_end = :periodEnd, hours_per_week = :hoursPerWeek,
                                             work_type = :workType, skills = :skills,
                                             questions = CAST(:questions AS jsonb), has_interview = :hasInterview,
                                             deadline = :deadline, status = :status
                        WHERE job_post_id = :postId
                        """)
                .param("postId", postId)
                .params(params(fields, status))
                .update();
    }

    private Map<String, Object> params(Fields fields, String status) {
        Map<String, Object> params = new HashMap<>();
        params.put("intro", fields.intro());
        params.put("stage", fields.stage());
        params.put("periodStart", fields.periodStart());
        params.put("periodEnd", fields.periodEnd());
        params.put("hoursPerWeek", fields.hoursPerWeek());
        params.put("workType", fields.workType());
        params.put("skills", fields.skills().toArray(String[]::new));
        params.put("questions", objectMapper.writeValueAsString(fields.questions()));
        params.put("hasInterview", fields.hasInterview());
        params.put("deadline", fields.deadline());
        params.put("status", status);
        return params;
    }

    /**
     * 모집 역할을 보낸 목록으로 맞춤. 있는 역할은 인원만 바꾸고(지원서가 이어지게), 없는 역할은 추가, 빠진 역할은 삭제
     *
     * @param roles 역할 → 인원
     */
    public void syncRoles(Long postId, Map<String, Integer> roles) {
        jdbcClient.sql("DELETE FROM job_post_roles WHERE job_post_id = :postId AND NOT (role = ANY(:roles))")
                .param("postId", postId)
                .param("roles", roles.keySet().toArray(String[]::new))
                .update();
        roles.forEach((role, headcount) -> jdbcClient.sql("""
                        INSERT INTO job_post_roles (job_post_id, role, headcount) VALUES (:postId, :role, :headcount)
                        ON CONFLICT (job_post_id, role) DO UPDATE SET headcount = EXCLUDED.headcount
                        """)
                .param("postId", postId)
                .param("role", role)
                .param("headcount", headcount)
                .update());
    }

    /**
     * 빼려는 역할 중 지원서가 있는 역할 (지원 취소 · 임시 저장 제외)
     */
    public List<String> rolesWithApplications(Long postId, Collection<String> keep) {
        return jdbcClient.sql("""
                        SELECT r.role FROM job_post_roles r
                        WHERE r.job_post_id = :postId AND NOT (r.role = ANY(:keep))
                          AND EXISTS (SELECT 1 FROM applications a WHERE a.job_post_role_id = r.job_post_role_id
                                      AND a.status NOT IN ('DRAFT', 'CANCELED'))
                        ORDER BY r.role
                        """)
                .param("postId", postId)
                .param("keep", keep.toArray(String[]::new))
                .query(String.class)
                .list();
    }

    public void delete(Long postId) {
        jdbcClient.sql("DELETE FROM job_posts WHERE job_post_id = :postId").param("postId", postId).update();
    }

    public Optional<Post> find(Long postId) {
        return withRoles(jdbcClient.sql(SELECT_POST + " WHERE p.job_post_id = :postId")
                .param("postId", postId)
                .query((rs, rowNum) -> post(rs))
                .list()).stream().findFirst();
    }

    /**
     * 같은 공고를 동시에 고치지 않게 잠금
     */
    public Optional<Long> lockTeamId(Long postId) {
        return jdbcClient.sql("SELECT team_id FROM job_posts WHERE job_post_id = :postId FOR UPDATE")
                .param("postId", postId)
                .query(Long.class)
                .optional();
    }

    /**
     * 같은 팀의 공고 올리기를 차례로 (게시 중 공고가 동시에 두 개 생기지 않게)
     */
    public void lockTeam(Long teamId) {
        jdbcClient.sql("SELECT team_id FROM teams WHERE team_id = :teamId FOR UPDATE")
                .param("teamId", teamId)
                .query(Long.class)
                .optional();
    }

    /**
     * 팀에 게시 중(OPEN이고 마감일이 지나지 않은) 공고가 있는지
     *
     * @param exceptPostId 올리려는 공고 자신 (작성이면 null)
     */
    public boolean hasOpenPost(Long teamId, LocalDate today, Long exceptPostId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM job_posts
                            WHERE team_id = :teamId AND status = 'OPEN' AND (deadline IS NULL OR deadline >= :today)
                              AND (CAST(:exceptId AS BIGINT) IS NULL OR job_post_id <> :exceptId))
                        """)
                .param("teamId", teamId)
                .param("today", today)
                .param("exceptId", exceptPostId)
                .query(Boolean.class)
                .single();
    }

    /**
     * 우리 팀 공고 (최근 순)
     */
    public List<Post> findByTeam(Long teamId) {
        return withRoles(jdbcClient.sql(SELECT_POST + " WHERE p.team_id = :teamId ORDER BY p.created_at DESC, p.job_post_id DESC")
                .param("teamId", teamId)
                .query((rs, rowNum) -> post(rs))
                .list());
    }

    /**
     * 모집 중이고 마감일이 지나지 않은 공고
     */
    public List<Post> findOpen(LocalDate today) {
        return withRoles(jdbcClient.sql(SELECT_POST + """
                         WHERE p.status = 'OPEN' AND (p.deadline IS NULL OR p.deadline >= :today)
                        """)
                .param("today", today)
                .query((rs, rowNum) -> post(rs))
                .list());
    }

    /**
     * 공고별 · 단계별 지원자 수 (임시 저장 · 지원 취소 제외)
     */
    public Map<Long, Map<String, Integer>> applicationCounts(Long teamId) {
        Map<Long, Map<String, Integer>> counts = new HashMap<>();
        jdbcClient.sql("""
                        SELECT r.job_post_id, a.status, COUNT(*) AS count
                        FROM applications a
                        JOIN job_post_roles r ON r.job_post_role_id = a.job_post_role_id
                        JOIN job_posts p ON p.job_post_id = r.job_post_id
                        WHERE p.team_id = :teamId AND a.status NOT IN ('DRAFT', 'CANCELED')
                        GROUP BY r.job_post_id, a.status
                        """)
                .param("teamId", teamId)
                .query((rs, rowNum) -> {
                    counts.computeIfAbsent(rs.getLong("job_post_id"), id -> new HashMap<>())
                            .put(rs.getString("status"), rs.getInt("count"));
                    return null;
                })
                .list();
        return counts;
    }

    /**
     * 내가 지원한 공고 (임시 저장 · 지원 취소 제외)
     */
    public Set<Long> appliedPostIds(Long userId, Collection<Long> postIds) {
        if (postIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbcClient.sql("""
                        SELECT DISTINCT r.job_post_id FROM applications a
                        JOIN job_post_roles r ON r.job_post_role_id = a.job_post_role_id
                        WHERE a.applicant_id = :userId AND r.job_post_id IN (:postIds)
                          AND a.status NOT IN ('DRAFT', 'CANCELED')
                        """)
                .param("userId", userId)
                .param("postIds", postIds)
                .query(Long.class)
                .list());
    }

    /**
     * 공고 맞춤 점수에 쓰는 기본 지원용 프로필
     */
    public Profile profile(Long userId) {
        return jdbcClient.sql("""
                        SELECT roles, skills, available_hours, work_type FROM applicant_profiles
                        WHERE user_id = :userId AND is_default
                        """)
                .param("userId", userId)
                .query((rs, rowNum) -> new Profile(strings(rs.getArray("roles")), strings(rs.getArray("skills")),
                        rs.getString("available_hours"), rs.getString("work_type")))
                .optional()
                .orElse(Profile.EMPTY);
    }

    public boolean isActiveMember(Long userId, Long teamId) {
        return !jdbcClient.sql("""
                        SELECT 1 FROM team_members WHERE team_id = :teamId AND user_id = :userId AND status = 'ACTIVE'
                        """)
                .param("teamId", teamId)
                .param("userId", userId)
                .query(Integer.class)
                .list().isEmpty();
    }

    private List<Post> withRoles(List<Post> posts) {
        if (posts.isEmpty()) {
            return posts;
        }
        Map<Long, List<PostRole>> roles = new LinkedHashMap<>();
        jdbcClient.sql("""
                        SELECT job_post_id, job_post_role_id, role, headcount FROM job_post_roles
                        WHERE job_post_id IN (:postIds) ORDER BY job_post_role_id
                        """)
                .param("postIds", posts.stream().map(Post::postId).toList())
                .query((rs, rowNum) -> {
                    roles.computeIfAbsent(rs.getLong("job_post_id"), id -> new ArrayList<>())
                            .add(new PostRole(rs.getLong("job_post_role_id"), rs.getString("role"),
                                    rs.getInt("headcount")));
                    return null;
                })
                .list();
        return posts.stream()
                .map(post -> new Post(post.postId(), post.teamId(), post.teamName(), post.fields(), post.status(),
                        post.createdAt(), List.copyOf(roles.getOrDefault(post.postId(), List.of()))))
                .toList();
    }

    private Post post(ResultSet rs) throws SQLException {
        String questions = rs.getString("questions");
        Fields fields = new Fields(rs.getString("intro"), rs.getString("stage"), date(rs, "period_start"),
                date(rs, "period_end"), (Integer) rs.getObject("hours_per_week", Integer.class),
                rs.getString("work_type"), strings(rs.getArray("skills")),
                questions == null ? List.of() : objectMapper.readValue(questions, new TypeReference<List<String>>() {
                }),
                rs.getBoolean("has_interview"), date(rs, "deadline"));
        return new Post(rs.getLong("job_post_id"), rs.getLong("team_id"), rs.getString("team_name"), fields,
                rs.getString("status"), rs.getTimestamp("created_at").toLocalDateTime(), List.of());
    }

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        Date date = rs.getDate(column);
        return date == null ? null : date.toLocalDate();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
