package com.plint.domain.issue.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.plint.domain.issue.entity.IssueType;
import com.plint.domain.issue.service.AssigneeRule.Member;
import com.plint.global.auth.Job;

class AssigneeRuleTest {

    private static final LocalDateTime EARLY = LocalDateTime.of(2026, 10, 1, 9, 0);
    private static final LocalDateTime LATE = LocalDateTime.of(2026, 10, 20, 9, 0);

    private static final Member OWNER = new Member(1L, true, true, Set.of(Job.BACKEND), 0, EARLY);
    private static final Member PLANNER_BUSY = new Member(2L, true, false, Set.of(Job.PLANNER), 3, EARLY);
    private static final Member PLANNER_FREE = new Member(3L, true, false, Set.of(Job.PLANNER, Job.DESIGN), 1, LATE);
    private static final Member PLANNER_NOT_ADMIN = new Member(4L, false, false, Set.of(Job.PLANNER), 0, EARLY);
    private static final Member DEVELOPER = new Member(5L, true, false, Set.of(Job.FRONTEND), 2, EARLY);
    private static final Member QA = new Member(6L, true, false, Set.of(Job.QA), 0, EARLY);

    @Test
    void 요구사항이_걸린_이슈는_미결_이슈가_적은_관리자_기획자에게() {
        List<Member> members = List.of(OWNER, PLANNER_BUSY, PLANNER_FREE, PLANNER_NOT_ADMIN, DEVELOPER);

        // 개발 타입이어도 요구사항이 걸리면 기획자
        assertThat(AssigneeRule.choose(IssueType.DEV, true, members)).isEqualTo(3L);
    }

    @Test
    void 기획_정책_디자인_이슈는_관리자_기획자에게() {
        List<Member> members = List.of(OWNER, PLANNER_BUSY, DEVELOPER);

        for (IssueType type : List.of(IssueType.PLANNING, IssueType.POLICY, IssueType.DESIGN)) {
            assertThat(AssigneeRule.choose(type, false, members)).isEqualTo(2L);
        }
    }

    @Test
    void 개발_QA_이슈는_관리자_개발자에게_QA_직무는_개발자가_아니다() {
        Member freeDeveloper = new Member(7L, true, false, Set.of(Job.BACKEND), 0, LATE);
        List<Member> members = List.of(PLANNER_FREE, DEVELOPER, freeDeveloper, QA);

        assertThat(AssigneeRule.choose(IssueType.DEV, false, members)).isEqualTo(7L);
        assertThat(AssigneeRule.choose(IssueType.QA, false, members)).isEqualTo(7L);
    }

    @Test
    void 미결_이슈_수가_같으면_먼저_합류한_사람() {
        Member early = new Member(8L, true, false, Set.of(Job.PLANNER), 1, EARLY);
        Member late = new Member(9L, true, false, Set.of(Job.PLANNER), 1, LATE);

        assertThat(AssigneeRule.choose(IssueType.PLANNING, true, List.of(late, early))).isEqualTo(8L);
    }

    @Test
    void 맞는_사람이_없으면_대표_관리자_아무도_없으면_null() {
        assertThat(AssigneeRule.choose(IssueType.PLANNING, true, List.of(OWNER, PLANNER_NOT_ADMIN, DEVELOPER)))
                .isEqualTo(1L);
        assertThat(AssigneeRule.choose(IssueType.DEV, false, List.of(OWNER, PLANNER_BUSY))).isEqualTo(1L);
        assertThat(AssigneeRule.choose(IssueType.PLANNING, true, List.of())).isNull();
    }

    @Test
    void AI_이슈_타입은_요구사항_분야로_정한다() {
        assertThat(IssueType.fromFields(Set.of("UX", "POLICY"))).isEqualTo(IssueType.POLICY);
        assertThat(IssueType.fromFields(Set.of("TECH", "UX"))).isEqualTo(IssueType.DESIGN);
        assertThat(IssueType.fromFields(Set.of("TECH"))).isEqualTo(IssueType.DEV);
        assertThat(IssueType.fromFields(Set.of())).isEqualTo(IssueType.PLANNING);
    }
}
