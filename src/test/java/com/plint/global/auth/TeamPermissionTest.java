package com.plint.global.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

@SpringBootTest
class TeamPermissionTest {

    @Autowired
    private TeamPermission teamPermission;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long teamId;

    @BeforeEach
    void setUp() {
        cleanUp();
        teamId = jdbcTemplate.queryForObject(
                "INSERT INTO teams (name, created_at) VALUES ('test-perm', now()) RETURNING team_id", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM team_members WHERE team_id IN (SELECT team_id FROM teams WHERE name LIKE 'test-%')");
        jdbcTemplate.update("DELETE FROM projects WHERE team_id IN (SELECT team_id FROM teams WHERE name LIKE 'test-%')");
        jdbcTemplate.update("DELETE FROM teams WHERE name LIKE 'test-%'");
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@perm.test.plint'");
    }

    @Test
    void 멤버면_권한_정보를_돌려준다() {
        long userId = member("owner", "ACTIVE", true, true, "PLANNER", "QA");

        TeamMembership membership = teamPermission.requireMember(userId, teamId);

        assertThat(membership.isAdmin()).isTrue();
        assertThat(membership.isOwner()).isTrue();
        assertThat(membership.jobs()).containsExactlyInAnyOrder(Job.PLANNER, Job.QA);
    }

    @Test
    void 팀에_없거나_승인_대기_내보낸_멤버는_403() {
        long outsider = user("outsider");
        long pending = member("pending", "PENDING_APPROVAL", false, false);
        long removed = member("removed", "REMOVED", false, false);

        for (long userId : new long[]{outsider, pending, removed}) {
            assertThatThrownBy(() -> teamPermission.requireMember(userId, teamId))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.TEAM_403_NOT_MEMBER);
        }
    }

    @Test
    void 관리자_대표_확인() {
        long admin = member("admin", "ACTIVE", true, false);
        long proposer = member("proposer", "ACTIVE", false, false);

        assertThat(teamPermission.requireAdmin(admin, teamId).memberId()).isPositive();
        assertForbidden(() -> teamPermission.requireAdmin(proposer, teamId));
        assertForbidden(() -> teamPermission.requireOwner(admin, teamId));
    }

    @Test
    void 직무_확인() {
        long planner = member("planner", "ACTIVE", false, false, "PLANNER");
        long backend = member("backend", "ACTIVE", false, false, "BACKEND");

        assertThat(teamPermission.requireAnyJob(planner, teamId, Job.PLANNER).isPlanner()).isTrue();
        assertThat(teamPermission.requireAnyJob(backend, teamId, Job.FRONTEND, Job.BACKEND).isDeveloper()).isTrue();
        assertForbidden(() -> teamPermission.requireAnyJob(backend, teamId, Job.PLANNER));
    }

    @Test
    void 관리자이면서_직무도_맞아야_한다() {
        long adminPlanner = member("adminplanner", "ACTIVE", true, false, "PLANNER");
        long adminDev = member("admindev", "ACTIVE", true, false, "BACKEND");
        long planner = member("planner", "ACTIVE", false, false, "PLANNER");

        assertThat(teamPermission.requireAdminWithAnyJob(adminPlanner, teamId, Job.PLANNER)).isNotNull();
        assertForbidden(() -> teamPermission.requireAdminWithAnyJob(adminDev, teamId, Job.PLANNER));
        assertForbidden(() -> teamPermission.requireAdminWithAnyJob(planner, teamId, Job.PLANNER));
    }

    @Test
    void 프로젝트로_팀_멤버를_확인한다() {
        long userId = member("member", "ACTIVE", false, false);
        long projectId = jdbcTemplate.queryForObject(
                "INSERT INTO projects (team_id, name, created_at) VALUES (?, 'p', now()) RETURNING project_id",
                Long.class, teamId);

        assertThat(teamPermission.requireProjectMember(userId, projectId).teamId()).isEqualTo(teamId);
        assertThatThrownBy(() -> teamPermission.requireProjectMember(userId, -1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PROJECT_404_NOT_FOUND);
    }

    private long user(String name) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO users (email, name, github_connected, created_at, updated_at)
                VALUES (?, ?, false, now(), now()) RETURNING user_id
                """, Long.class, name + "@perm.test.plint", name);
    }

    private long member(String name, String status, boolean isAdmin, boolean isOwner, String... jobs) {
        long userId = user(name);
        long memberId = jdbcTemplate.queryForObject("""
                INSERT INTO team_members (team_id, user_id, is_admin, is_owner, status, created_at)
                VALUES (?, ?, ?, ?, ?, now()) RETURNING team_member_id
                """, Long.class, teamId, userId, isAdmin, isOwner, status);
        for (String job : jobs) {
            jdbcTemplate.update("INSERT INTO team_member_jobs (team_member_id, job) VALUES (?, ?)", memberId, job);
        }
        return userId;
    }

    private void assertForbidden(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMMON_403_FORBIDDEN);
    }
}
