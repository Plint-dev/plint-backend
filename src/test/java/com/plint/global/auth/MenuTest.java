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
    void 개발은_태스크를_본다() {
        assertThat(Menu.visibleTo(Set.of(Job.BACKEND)))
                .containsExactly(HOME, ISSUE, TASK, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);
        assertThat(Menu.visibleTo(Set.of(Job.FRONTEND))).contains(TASK).doesNotContain(REQUIREMENT);
    }

    @Test
    void 디자인_QA_직무_미정은_공통_메뉴만_본다() {
        Set<Menu> common = Set.of(HOME, ISSUE, SCHEDULE, FEEDBACK, TEAM_RULE, MEMBER);
        assertThat(Menu.visibleTo(Set.of(Job.DESIGN))).containsExactlyInAnyOrderElementsOf(common);
        assertThat(Menu.visibleTo(Set.of(Job.QA))).containsExactlyInAnyOrderElementsOf(common);
        assertThat(Menu.visibleTo(Set.of())).containsExactlyInAnyOrderElementsOf(common);
    }

    @Test
    void 직무가_여러_개면_메뉴를_합친다() {
        assertThat(Menu.visibleTo(Set.of(Job.PLANNER, Job.BACKEND))).contains(DOCUMENT, REQUIREMENT, TASK);
    }
}
