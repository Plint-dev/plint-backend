package com.plint.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.plint.domain.task.repository.TaskRepository.Member;
import com.plint.domain.task.service.TaskGenerator.Generated;
import com.plint.domain.task.service.TaskPlacement.Placed;

class TaskPlacementTest {

    // 2026-11-12 목요일 → 첫 작업일 11-13 금요일
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 12);

    @Test
    void 한_사람의_태스크는_주말을_건너뛰며_차례로_놓는다() {
        List<Placed> placed = TaskPlacement.place(List.of(
                new Generated(1L, "가입 폼", null, "FRONTEND", 2),
                new Generated(1L, "입력 검사", null, "FRONTEND", 1)), List.of(new Member(10L, Set.of("FRONTEND"))),
                Map.of(), TODAY);

        assertThat(placed.get(0).assigneeId()).isEqualTo(10L);
        assertThat(placed.get(0).startDate()).isEqualTo(LocalDate.of(2026, 11, 13));
        assertThat(placed.get(0).endDate()).isEqualTo(LocalDate.of(2026, 11, 16));
        assertThat(placed.get(1).startDate()).isEqualTo(LocalDate.of(2026, 11, 17));
        assertThat(placed.get(1).endDate()).isEqualTo(LocalDate.of(2026, 11, 17));
    }

    @Test
    void 같은_요구사항은_같은_사람에게_새_요구사항은_먼저_비는_사람에게() {
        List<Member> members = List.of(new Member(10L, Set.of("BACKEND")), new Member(11L, Set.of("BACKEND", "FRONTEND")));
        List<Placed> placed = TaskPlacement.place(List.of(
                new Generated(1L, "가입 API", null, "BACKEND", 3),
                new Generated(1L, "가입 메일", null, "BACKEND", 1),
                new Generated(2L, "결제 API", null, "BACKEND", 2)), members, Map.of(), TODAY);

        assertThat(placed).extracting(Placed::assigneeId).containsExactly(10L, 10L, 11L);
        assertThat(placed.get(2).startDate()).isEqualTo(LocalDate.of(2026, 11, 13));
    }

    @Test
    void 이미_맡은_태스크가_끝난_뒤부터_놓고_직무_사람이_없으면_담당자를_비운다() {
        List<Placed> placed = TaskPlacement.place(List.of(
                new Generated(1L, "가입 API", null, "BACKEND", 1),
                new Generated(1L, "가입 QA", null, "QA", 2)), List.of(new Member(10L, Set.of("BACKEND"))),
                Map.of(10L, LocalDate.of(2026, 11, 20)), TODAY);

        assertThat(placed.get(0).startDate()).isEqualTo(LocalDate.of(2026, 11, 23));
        assertThat(placed.get(1).assigneeId()).isNull();
        assertThat(placed.get(1).startDate()).isEqualTo(LocalDate.of(2026, 11, 13));
        assertThat(placed.get(1).endDate()).isEqualTo(LocalDate.of(2026, 11, 16));
    }
}
