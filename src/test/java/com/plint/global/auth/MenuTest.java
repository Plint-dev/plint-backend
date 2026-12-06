package com.plint.global.auth;

import static com.plint.global.auth.Menu.DOCUMENT;
import static com.plint.global.auth.Menu.FEEDBACK;
import static com.plint.global.auth.Menu.HOME;
import static com.plint.global.auth.Menu.ISSUE;
import static com.plint.global.auth.Menu.MEMBER;
import static com.plint.global.auth.Menu.REQUIREMENT;
import static com.plint.global.auth.Menu.SCHEDULE;
import static com.plint.global.auth.Menu.TASK;
import static com.plint.global.auth.Menu.TEAM_RULE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

class MenuTest {

    @Test
    void 기획은_기획서와_요구사항을_본다() {
        assertThat(Menu.visibleTo(Set.of(Job.PLANNER)))
                .containsExactly(HOME, DOCUMENT, REQUIREMENT, ISSUE, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);
    }

    @Test
    void 개발은_기획서와_태스크를_본다() {
        assertThat(Menu.visibleTo(Set.of(Job.BACKEND)))
                .containsExactly(HOME, DOCUMENT, TASK, ISSUE, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);
        assertThat(Menu.visibleTo(Set.of(Job.FRONTEND))).contains(DOCUMENT, TASK).doesNotContain(REQUIREMENT);
    }

    @Test
    void 디자인_QA는_기획서와_이슈만_본다() {
        assertThat(Menu.visibleTo(Set.of(Job.DESIGN))).containsExactly(DOCUMENT, ISSUE);
        assertThat(Menu.visibleTo(Set.of(Job.QA))).containsExactly(DOCUMENT, ISSUE);
        assertThat(Menu.visibleTo(Set.of(Job.DESIGN, Job.QA))).containsExactly(DOCUMENT, ISSUE);
    }

    @Test
    void 직무_미정은_공통_메뉴만_본다() {
        assertThat(Menu.visibleTo(Set.of())).containsExactly(HOME, ISSUE, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);
    }

    @Test
    void 직무가_여러_개면_메뉴를_합친다() {
        assertThat(Menu.visibleTo(Set.of(Job.PLANNER, Job.BACKEND)))
                .containsExactly(HOME, DOCUMENT, REQUIREMENT, TASK, ISSUE, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);
        assertThat(Menu.visibleTo(Set.of(Job.QA, Job.FRONTEND)))
                .containsExactly(HOME, DOCUMENT, TASK, ISSUE, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);
    }

    @Test
    void 관리자는_직무와_상관없이_홈_팀_규칙_멤버를_본다() {
        // 대표 관리자가 직무를 QA만 둬도 멤버 · 역할 화면에서 직무 · 권한을 바꿀 수 있어야 함
        assertThat(Menu.visibleTo(Set.of(Job.QA), true))
                .containsExactly(HOME, DOCUMENT, ISSUE, TEAM_RULE, MEMBER);
        assertThat(Menu.visibleTo(Set.of(Job.QA), false)).containsExactly(DOCUMENT, ISSUE);
        assertThat(Menu.visibleTo(Set.of(Job.PLANNER), true)).isEqualTo(Menu.visibleTo(Set.of(Job.PLANNER)));
    }
}
