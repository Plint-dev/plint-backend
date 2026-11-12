package com.plint.domain.github.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.plint.domain.github.service.TaskLabels.Label;

class TaskLabelsTest {

    @Test
    void 브랜치_제목_커밋에서_태스크_번호를_찾는다() {
        assertThat(TaskLabels.find("feature/T-08-signup-form")).containsExactly(new Label(8, null));
        assertThat(TaskLabels.find("fix/t-3-2")).containsExactly(new Label(3, 2));
        assertThat(TaskLabels.find("T-08 가입 폼 · T-12-1 결제", "T-08")).containsExactly(new Label(8, null),
                new Label(12, 1));
        assertThat(TaskLabels.find("PT-08 · T-08x · release-2026", null)).isEmpty();
    }
}
