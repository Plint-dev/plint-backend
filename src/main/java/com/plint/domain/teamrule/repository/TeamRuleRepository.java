package com.plint.domain.teamrule.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.teamrule.dto.RecheckStatusResponse;
import com.plint.domain.teamrule.dto.RuleResponse.RuleProject;

/**
 * 팀 규칙 · 규칙 위반 이슈
 */
@Repository
@RequiredArgsConstructor
public class TeamRuleRepository {

    private static final String OPEN = "('DISCUSSION', 'REQUESTING', 'HELD')";
    private static final String RULE_COLUMNS = "r.team_rule_id, r.team_id, r.content, r.category, r.active, r.all_projects";
    // 규칙 r이 프로젝트 %s에 적용되는지
    private static final String APPLIES = """
            (r.all_projects OR EXISTS (SELECT 1 FROM team_rule_projects rp
                                       WHERE rp.team_rule_id = r.team_rule_id AND rp.project_id = %s))""";

    private final JdbcClient jdbcClient;

    /**
     * @param allProjects 팀의 모든 프로젝트에 적용하는지 (false면 team_rule_projects의 프로젝트만)
     */
    public record Rule(Long ruleId, Long teamId, String content, String category, boolean active, boolean allProjects) {
    }

    /**
     * @param violationIssueIds 이 규칙을 위반한 미결 이슈
     */
    public record RuleWithViolations(Rule rule, List<Long> violationIssueIds) {
    }

    /**
     * 삭제하지 않은 규칙 (먼저 만든 순)
     */
    public List<RuleWithViolations> findByTeam(Long teamId) {
        return jdbcClient.sql("""
                        SELECT %s,
                               ARRAY(SELECT i.issue_id FROM issues i
                                     WHERE i.team_rule_id = r.team_rule_id AND i.status IN %s
                                     ORDER BY i.issue_id) AS issue_ids
                        FROM team_rules r
                        WHERE r.team_id = :teamId AND r.deleted_at IS NULL
                        ORDER BY r.created_at, r.team_rule_id
                        """.formatted(RULE_COLUMNS, OPEN))
                .param("teamId", teamId)
                .query((rs, rowNum) -> new RuleWithViolations(rule(rs), longs(rs.getArray("issue_ids"))))
                .list();
    }

    /**
     * 삭제하지 않은 규칙을 잠그고 꺼냄
     */
    public Optional<Rule> findForUpdate(Long ruleId) {
        return jdbcClient.sql("""
                        SELECT %s FROM team_rules r
                        WHERE r.team_rule_id = :id AND r.deleted_at IS NULL FOR UPDATE
                        """.formatted(RULE_COLUMNS))
                .param("id", ruleId)
                .query((rs, rowNum) -> rule(rs))
                .optional();
    }

    /**
     * 재검사할 때: 켜져 있고 삭제하지 않은 규칙만
     */
    public Optional<Rule> findActive(Long ruleId) {
        return jdbcClient.sql("""
                        SELECT %s FROM team_rules r
                        WHERE r.team_rule_id = :id AND r.deleted_at IS NULL AND r.active
                        """.formatted(RULE_COLUMNS))
                .param("id", ruleId)
                .query((rs, rowNum) -> rule(rs))
                .optional();
    }

    /**
     * 같은 팀의 규칙 추가 · 수정을 차례로 (같은 문장이 동시에 두 번 들어가지 않게)
     */
    public void lockTeam(Long teamId) {
        jdbcClient.sql("SELECT team_id FROM teams WHERE team_id = :teamId FOR UPDATE")
                .param("teamId", teamId)
                .query(Long.class)
                .optional();
    }

    /**
     * 같은 팀 · 삭제 안 된 규칙 중 앞뒤 · 연속 공백을 정리한 문장이 같은 것이 있는지
     *
     * @param exceptRuleId 고치는 규칙 자신 (추가면 null)
     */
    public boolean existsSameContent(Long teamId, String normalized, Long exceptRuleId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM team_rules
                            WHERE team_id = :teamId AND deleted_at IS NULL
                              AND btrim(regexp_replace(content, '\\s+', ' ', 'g')) = :content
                              AND (CAST(:exceptId AS BIGINT) IS NULL OR team_rule_id <> :exceptId))
                        """)
                .param("teamId", teamId)
                .param("content", normalized)
                .param("exceptId", exceptRuleId)
                .query(Boolean.class)
                .single();
    }

    public Long insert(Long teamId, String content, String category, boolean allProjects) {
        return jdbcClient.sql("""
                        INSERT INTO team_rules (team_id, content, category, active, all_projects, created_at)
                        VALUES (:teamId, :content, :category, true, :allProjects, now()) RETURNING team_rule_id
                        """)
                .param("teamId", teamId)
                .param("content", content)
                .param("category", category)
                .param("allProjects", allProjects)
                .query(Long.class)
                .single();
    }

    public void update(Long ruleId, String content, String category, boolean active, boolean allProjects) {
        jdbcClient.sql("""
                        UPDATE team_rules SET content = :content, category = :category, active = :active,
                                              all_projects = :allProjects
                        WHERE team_rule_id = :id
                        """)
                .param("content", content)
                .param("category", category)
                .param("active", active)
                .param("allProjects", allProjects)
                .param("id", ruleId)
                .update();
    }

    /**
     * 고른 적용 프로젝트를 통째로 바꿈 (전체 적용이면 빈 목록)
     */
    public void replaceProjects(Long ruleId, List<Long> projectIds) {
        jdbcClient.sql("DELETE FROM team_rule_projects WHERE team_rule_id = :id").param("id", ruleId).update();
        for (Long projectId : projectIds) {
            jdbcClient.sql("INSERT INTO team_rule_projects (team_rule_id, project_id) VALUES (:id, :projectId)")
                    .param("id", ruleId)
                    .param("projectId", projectId)
                    .update();
        }
    }

    /**
     * 고른 적용 프로젝트 ID (전체 적용이면 빈 목록)
     */
    public List<Long> projectIds(Long ruleId) {
        return jdbcClient.sql("SELECT project_id FROM team_rule_projects WHERE team_rule_id = :id ORDER BY project_id")
                .param("id", ruleId)
                .query(Long.class)
                .list();
    }

    /**
     * 팀 규칙별 고른 적용 프로젝트 (삭제한 프로젝트 제외, 이름순)
     */
    public Map<Long, List<RuleProject>> projectsByRule(Long teamId) {
        Map<Long, List<RuleProject>> projects = new LinkedHashMap<>();
        jdbcClient.sql("""
                        SELECT rp.team_rule_id, p.project_id, p.name
                        FROM team_rule_projects rp
                        JOIN team_rules r ON r.team_rule_id = rp.team_rule_id
                        JOIN projects p ON p.project_id = rp.project_id
                        WHERE r.team_id = :teamId AND r.deleted_at IS NULL AND p.deleted_at IS NULL
                        ORDER BY p.name, p.project_id
                        """)
                .param("teamId", teamId)
                .query(rs -> {
                    projects.computeIfAbsent(rs.getLong("team_rule_id"), id -> new ArrayList<>())
                            .add(new RuleProject(rs.getLong("project_id"), rs.getString("name")));
                });
        return projects;
    }

    /**
     * 그 중 이 팀의 삭제 안 된 프로젝트 수 (적용 프로젝트 검사)
     */
    public int countTeamProjects(Long teamId, List<Long> projectIds) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM projects
                        WHERE team_id = :teamId AND deleted_at IS NULL AND project_id IN (:ids)
                        """)
                .param("teamId", teamId)
                .param("ids", projectIds)
                .query(Integer.class)
                .single();
    }

    /**
     * 새 버전 뒤 재검사할 규칙: 켜져 있고 이 프로젝트에 적용되는 팀 규칙
     */
    public List<Long> activeRuleIdsFor(Long teamId, Long projectId) {
        return jdbcClient.sql("""
                        SELECT r.team_rule_id FROM team_rules r
                        WHERE r.team_id = :teamId AND r.deleted_at IS NULL AND r.active AND %s
                        ORDER BY r.created_at, r.team_rule_id
                        """.formatted(APPLIES.formatted(":projectId")))
                .param("teamId", teamId)
                .param("projectId", projectId)
                .query(Long.class)
                .list();
    }

    /**
     * 규칙이 이 프로젝트에 적용되는지 (재검사가 AI를 기다리는 사이 적용 프로젝트를 바꿨는지 확인)
     */
    public boolean appliesTo(Long ruleId, Long projectId) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM team_rules r WHERE r.team_rule_id = :id AND %s)"
                        .formatted(APPLIES.formatted(":projectId")))
                .param("id", ruleId)
                .param("projectId", projectId)
                .query(Boolean.class)
                .single();
    }

    /**
     * 이력을 위해 삭제 시각만 기록 (검사에서도 빠짐)
     */
    public void softDelete(Long ruleId) {
        jdbcClient.sql("UPDATE team_rules SET deleted_at = now(), active = false WHERE team_rule_id = :id")
                .param("id", ruleId)
                .update();
    }

    /**
     * 재검사할 프로젝트: 규칙이 적용되는 팀 프로젝트(숨기거나 삭제한 프로젝트 제외) 중 분석이 끝난 기획서 버전이 있는 곳
     * (새 버전을 확인하는 중이면 앞 버전으로 검사)
     */
    public List<Long> projectsToRecheck(Long ruleId) {
        return jdbcClient.sql("""
                        SELECT p.project_id FROM team_rules r JOIN projects p ON p.team_id = r.team_id
                        WHERE r.team_rule_id = :ruleId AND p.hidden_at IS NULL AND p.deleted_at IS NULL AND %s
                          AND EXISTS (SELECT 1 FROM document_versions v WHERE v.project_id = p.project_id AND v.status = 'READY')
                        ORDER BY p.project_id
                        """.formatted(APPLIES.formatted("p.project_id")))
                .param("ruleId", ruleId)
                .query(Long.class)
                .list();
    }

    /**
     * 규칙을 바꿨을 때 알릴 사람: 이 규칙 위반 미결 이슈의 담당자 → 이슈들
     */
    public record OpenViolation(Long issueId, Long projectId, Long assigneeId) {
    }

    public List<OpenViolation> openViolations(Long ruleId) {
        return openViolations(ruleId, false);
    }

    /**
     * @param outsideOnly 지금 적용 프로젝트가 아닌 곳의 이슈만 (적용 프로젝트를 줄였을 때)
     */
    public List<OpenViolation> openViolations(Long ruleId, boolean outsideOnly) {
        return jdbcClient.sql("""
                        SELECT i.issue_id, i.project_id, i.assignee_id FROM issues i
                        JOIN team_rules r ON r.team_rule_id = i.team_rule_id
                        WHERE i.team_rule_id = :ruleId AND i.status IN %s %s ORDER BY i.issue_id
                        """.formatted(OPEN, outside(outsideOnly)))
                .param("ruleId", ruleId)
                .query((rs, rowNum) -> new OpenViolation(rs.getLong("issue_id"), rs.getLong("project_id"),
                        rs.getObject("assignee_id", Long.class)))
                .list();
    }

    /**
     * 규칙을 고치거나 끄거나 지우면 그 규칙의 열린 위반 이슈를 닫음 (RULE_CHANGED). 다시 켜거나 고친 문장으로 재검사하면 새로 만듦
     */
    public int closeOpenViolations(Long ruleId) {
        return closeOpenViolations(ruleId, false);
    }

    /**
     * @param outsideOnly 지금 적용 프로젝트가 아닌 곳의 이슈만 (적용 프로젝트를 줄였을 때)
     */
    public int closeOpenViolations(Long ruleId, boolean outsideOnly) {
        return jdbcClient.sql("""
                        UPDATE issues i SET status = 'CLOSED', close_reason = 'RULE_CHANGED', updated_at = now()
                        FROM team_rules r
                        WHERE r.team_rule_id = i.team_rule_id AND i.team_rule_id = :ruleId AND i.status IN %s %s
                        """.formatted(OPEN, outside(outsideOnly)))
                .param("ruleId", ruleId)
                .update();
    }

    private static String outside(boolean outsideOnly) {
        return outsideOnly ? "AND NOT " + APPLIES.formatted("i.project_id") : "";
    }

    /**
     * 재검사 작업 상태와 그 작업이 만든 위반 이슈 수. jobIds가 비면 진행 중(QUEUED · RUNNING)인 작업만. 팀 프로젝트의 작업만 돌려줌
     */
    public List<RecheckStatusResponse> rechecks(Long teamId, List<Long> jobIds) {
        String filter = jobIds.isEmpty() ? "j.status IN ('QUEUED', 'RUNNING')" : "j.ai_job_id IN (:jobIds)";
        var spec = jdbcClient.sql("""
                        SELECT j.ai_job_id, j.project_id, j.target_id, j.status, j.error_message,
                               (SELECT COUNT(*) FROM issues i
                                WHERE i.team_rule_id = j.target_id AND i.project_id = j.project_id
                                  AND i.created_at >= j.created_at
                                  AND (j.finished_at IS NULL OR i.created_at <= j.finished_at)) AS issue_count
                        FROM ai_jobs j JOIN projects p ON p.project_id = j.project_id
                        WHERE p.team_id = :teamId AND j.kind = 'RULE_RECHECK' AND %s
                        ORDER BY j.ai_job_id
                        """.formatted(filter))
                .param("teamId", teamId);
        if (!jobIds.isEmpty()) {
            spec = spec.param("jobIds", jobIds);
        }
        return spec.query((rs, rowNum) -> new RecheckStatusResponse(rs.getLong("ai_job_id"), rs.getLong("project_id"),
                        rs.getObject("target_id", Long.class), rs.getString("status"), rs.getString("error_message"),
                        rs.getInt("issue_count")))
                .list();
    }

    private static Rule rule(ResultSet rs) throws SQLException {
        return new Rule(rs.getLong("team_rule_id"), rs.getLong("team_id"), rs.getString("content"),
                rs.getString("category"), rs.getBoolean("active"), rs.getBoolean("all_projects"));
    }

    private static List<Long> longs(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        return Arrays.stream((Object[]) array.getArray()).map(value -> ((Number) value).longValue()).toList();
    }
}
