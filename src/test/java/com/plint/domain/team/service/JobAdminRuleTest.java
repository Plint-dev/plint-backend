package com.plint.domain.team.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.plint.domain.team.service.JobAdminRule.Admin;
import com.plint.global.auth.Job;

class JobAdminRuleTest {

    private final Admin plannerOwner = new Admin(1L, true, Set.of(Job.PLANNER));
    private final Admin backendAdmin = new Admin(2L, true, Set.of(Job.BACKEND));
    private final Admin frontendMember = new Admin(3L, false, Set.of(Job.FRONTEND));

    @Test
    void 개발_묶음의_마지막_관리자를_해제하면_막는다() {
        List<Admin> members = List.of(plannerOwner, backendAdmin, frontendMember);

        assertThat(JobAdminRule.leavesJobWithoutAdmin(members, new Admin(2L, false, Set.of(Job.BACKEND)))).isTrue();
    }

    @Test
    void 프론트엔드_관리자가_있으면_백엔드_관리자는_해제할_수_있다() {
        Admin frontendAdmin = new Admin(3L, true, Set.of(Job.FRONTEND));
        List<Admin> members = List.of(plannerOwner, backendAdmin, frontendAdmin);

        assertThat(JobAdminRule.leavesJobWithoutAdmin(members, new Admin(2L, false, Set.of(Job.BACKEND)))).isFalse();
    }

    @Test
    void 마지막_관리자가_팀에서_빠지면_막는다() {
        List<Admin> members = List.of(plannerOwner, backendAdmin, frontendMember);

        assertThat(JobAdminRule.leavesJobWithoutAdmin(members, Admin.removed(2L))).isTrue();
    }

    @Test
    void 관리자의_직무에서_기획을_빼면_기획_관리자가_없어져_막는다() {
        List<Admin> members = List.of(plannerOwner, backendAdmin);

        assertThat(JobAdminRule.leavesJobWithoutAdmin(members, new Admin(1L, true, Set.of(Job.QA)))).isTrue();
    }

    @Test
    void 처음부터_관리자가_없던_묶음은_막지_않는다() {
        // 개발 직무 관리자가 아직 없는 팀
        List<Admin> members = List.of(plannerOwner, frontendMember);

        assertThat(JobAdminRule.leavesJobWithoutAdmin(members, Admin.removed(3L))).isFalse();
    }

    @Test
    void 관리자가_아닌_멤버의_변경은_막지_않는다() {
        List<Admin> members = List.of(plannerOwner, backendAdmin, frontendMember);

        assertThat(JobAdminRule.leavesJobWithoutAdmin(members, new Admin(3L, false, Set.of(Job.DESIGN)))).isFalse();
    }
}
