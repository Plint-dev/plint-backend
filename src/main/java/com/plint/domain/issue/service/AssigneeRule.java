package com.plint.domain.issue.service;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import com.plint.domain.issue.entity.IssueType;
import com.plint.global.auth.Job;

/**
 * 이슈 담당자 기본값 규칙
 * - 요구사항이 걸렸거나 기획 · 정책 · 디자인 이슈 → 관리자 기획자
 * - 개발 · QA 이슈 → 관리자 개발자
 * - 후보가 여럿이면 미결 이슈가 적은 사람, 같으면 먼저 합류한 사람
 * - 후보가 없으면 대표 관리자
 */
public final class AssigneeRule {

    private AssigneeRule() {
    }

    /**
     * @param openIssues 맡은 미결 이슈 수 (논의 · 의견 요청 중 · 보류)
     */
    public record Member(Long userId, boolean admin, boolean owner, Set<Job> jobs, int openIssues,
                         LocalDateTime joinedAt) {
    }

    /**
     * @return 담당자 user id (팀에 활성 멤버가 아무도 없으면 null)
     */
    public static Long choose(IssueType type, boolean requirementLinked, List<Member> members) {
        boolean planner = requirementLinked || type.decidedByPlanner();
        return members.stream()
                .filter(Member::admin)
                .filter(member -> planner
                        ? member.jobs().contains(Job.PLANNER)
                        : member.jobs().stream().anyMatch(Job::isDeveloper))
                .min(Comparator.comparingInt(Member::openIssues)
                        .thenComparing(Member::joinedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Member::userId))
                .map(Member::userId)
                .orElseGet(() -> members.stream().filter(Member::owner).map(Member::userId).findFirst().orElse(null));
    }

    // 같은 분석에서 여러 이슈를 맡길 때 한 사람에게 몰리지 않게 맡은 수를 바로 늘림
    public static void countAssigned(List<Member> members, Long assigneeId) {
        for (int i = 0; i < members.size(); i++) {
            Member member = members.get(i);
            if (member.userId().equals(assigneeId)) {
                members.set(i, new Member(member.userId(), member.admin(), member.owner(), member.jobs(),
                        member.openIssues() + 1, member.joinedAt()));
            }
        }
    }
}
