package com.plint.domain.team.service;

import java.util.Collection;
import java.util.Set;
import java.util.function.Predicate;

import com.plint.global.auth.Job;

/**
 * 기획 · 개발 직무에는 관리자가 1명 이상 있어야 한다는 규칙.
 * 관리자가 있던 직무 묶음(기획 = PLANNER, 개발 = FRONTEND · BACKEND)이 0명이 되는 변경만 막음.
 * 처음부터 관리자가 없던 묶음(예: 아직 개발자가 없는 팀)은 막지 않음
 */
public final class JobAdminRule {

    private static final Set<Predicate<Job>> GROUPS = Set.of(job -> job == Job.PLANNER, Job::isDeveloper);

    private JobAdminRule() {
    }

    /**
     * @param members 팀의 활동 중인 멤버 전체 (바뀌기 전)
     * @param after   바뀐 뒤의 대상 멤버. 팀에서 빠지면 관리자가 아니고 직무가 없는 것으로 넘김
     */
    public static boolean leavesJobWithoutAdmin(Collection<Admin> members, Admin after) {
        for (Predicate<Job> group : GROUPS) {
            long before = members.stream().filter(member -> isGroupAdmin(member, group)).count();
            long changed = members.stream()
                    .map(member -> member.memberId().equals(after.memberId()) ? after : member)
                    .filter(member -> isGroupAdmin(member, group))
                    .count();
            if (before > 0 && changed == 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isGroupAdmin(Admin member, Predicate<Job> group) {
        return member.isAdmin() && member.jobs().stream().anyMatch(group);
    }

    /**
     * 규칙 계산에 필요한 멤버 정보
     */
    public record Admin(Long memberId, boolean isAdmin, Set<Job> jobs) {

        public static Admin removed(Long memberId) {
            return new Admin(memberId, false, Set.of());
        }
    }
}
