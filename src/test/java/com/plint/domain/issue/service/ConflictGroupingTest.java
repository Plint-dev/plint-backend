package com.plint.domain.issue.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.plint.domain.issue.service.ConflictGrouping.Group;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Conflict;

class ConflictGroupingTest {

    private static long nextId = 1;

    private static Conflict conflict(String verdict, String severity, long a, long b, String... fields) {
        return new Conflict(nextId++, verdict, severity, "제목 " + a + "↔" + b, "이유", List.of(a, b),
                Set.of(fields));
    }

    @Test
    void 서로_모두_충돌이면_하나로_묶는다() {
        Conflict ab = conflict("NUMERIC", "HIGH", 1, 2, "POLICY");
        Conflict ac = conflict("NUMERIC", "MEDIUM", 1, 3, "TECH");
        Conflict bc = conflict("NUMERIC", "LOW", 2, 3);

        List<Group> groups = ConflictGrouping.group(List.of(ab, ac, bc));

        assertThat(groups).hasSize(1);
        Group group = groups.getFirst();
        assertThat(group.lead()).isEqualTo(ab);
        assertThat(group.conflicts()).containsExactly(ab, ac, bc);
        assertThat(group.requirementIds()).containsExactly(1L, 2L, 3L);
        assertThat(group.fields()).containsExactlyInAnyOrder("POLICY", "TECH");
    }

    @Test
    void 충돌_종류가_다르면_따로_둔다() {
        Conflict ab = conflict("CONTRADICTION", "HIGH", 1, 2);
        Conflict ac = conflict("AMBIGUOUS", "MEDIUM", 1, 3);

        List<Group> groups = ConflictGrouping.group(List.of(ab, ac));

        assertThat(groups).extracting(Group::lead).containsExactly(ab, ac);
    }

    @Test
    void 사슬로만_이어지면_묶지_않는다() {
        // A↔B, B↔C, C↔D만 있고 A↔C · B↔D 판정은 없음
        Conflict ab = conflict("NUMERIC", "HIGH", 1, 2);
        Conflict bc = conflict("NUMERIC", "MEDIUM", 2, 3);
        Conflict cd = conflict("NUMERIC", "LOW", 3, 4);

        List<Group> groups = ConflictGrouping.group(List.of(ab, bc, cd));

        assertThat(groups).hasSize(3);
        assertThat(groups).extracting(Group::requirementIds)
                .containsExactly(List.of(1L, 2L), List.of(2L, 3L), List.of(3L, 4L));
    }

    @Test
    void 한_쌍만_빠져도_그_요구사항은_따로_둔다() {
        // A·B·C는 서로 모두 충돌, D는 A와만 충돌
        Conflict ab = conflict("NUMERIC", "HIGH", 1, 2);
        Conflict ad = conflict("NUMERIC", "HIGH", 1, 4);
        Conflict ac = conflict("NUMERIC", "MEDIUM", 1, 3);
        Conflict bc = conflict("NUMERIC", "MEDIUM", 2, 3);

        List<Group> groups = ConflictGrouping.group(List.of(ab, ad, ac, bc));

        assertThat(groups).extracting(Group::requirementIds)
                .containsExactly(List.of(1L, 2L, 3L), List.of(1L, 4L));
    }
}
