package com.plint.domain.issue.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.plint.domain.requirement.repository.ConflictCandidateRepository.Conflict;

/**
 * 같은 원인의 충돌 판정을 이슈 하나로 묶음 (TC-12 중복 이슈).
 * 충돌 종류(verdict)가 같고, 묶인 요구사항이 서로 모두 충돌로 판정된 경우에만 묶음.
 * A↔B, A↔C, B↔C가 모두 같은 종류면 하나로, A↔B · B↔C만 있으면(A↔C 판정 없음) 따로 둠
 */
final class ConflictGrouping {

    private ConflictGrouping() {
    }

    /**
     * 묶음 하나. 대표 판정(가장 먼저 온 = 심각도가 가장 높은)의 제목 · 설명을 씀
     */
    record Group(Conflict lead, List<Conflict> conflicts, List<Long> requirementIds, Set<String> fields) {
    }

    /**
     * @param conflicts 심각도 높은 순으로 정렬된 판정
     * @return 묶음 (입력 순서 유지)
     */
    static List<Group> group(List<Conflict> conflicts) {
        Set<String> pairs = new HashSet<>();
        for (Conflict conflict : conflicts) {
            pairs.add(key(conflict.verdict(), conflict.requirementIds().get(0), conflict.requirementIds().get(1)));
        }
        List<Building> groups = new ArrayList<>();
        for (Conflict conflict : conflicts) {
            Building target = groups.stream()
                    .filter(group -> group.accepts(conflict, pairs))
                    .findFirst()
                    .orElse(null);
            if (target == null) {
                target = new Building(conflict.verdict());
                groups.add(target);
            }
            target.add(conflict);
        }
        return groups.stream().map(Building::toGroup).toList();
    }

    private static String key(String verdict, Long a, Long b) {
        return verdict + ":" + Math.min(a, b) + ":" + Math.max(a, b);
    }

    private static final class Building {

        private final String verdict;
        private final List<Conflict> conflicts = new ArrayList<>();
        private final LinkedHashSet<Long> requirementIds = new LinkedHashSet<>();
        private final LinkedHashSet<String> fields = new LinkedHashSet<>();

        private Building(String verdict) {
            this.verdict = verdict;
        }

        /**
         * 같은 종류이고, 한쪽 요구사항이 이미 들어 있으며, 새로 들어올 요구사항이 기존 모두와 같은 종류로 충돌일 때만
         */
        private boolean accepts(Conflict conflict, Set<String> pairs) {
            if (!verdict.equals(conflict.verdict())) {
                return false;
            }
            Long a = conflict.requirementIds().get(0);
            Long b = conflict.requirementIds().get(1);
            boolean hasA = requirementIds.contains(a);
            boolean hasB = requirementIds.contains(b);
            if (hasA == hasB) {
                // 둘 다 있으면 이미 서로 충돌인 묶음 안의 쌍, 둘 다 없으면 이어지지 않음
                return hasA;
            }
            Long incoming = hasA ? b : a;
            return requirementIds.stream().allMatch(member -> pairs.contains(key(verdict, member, incoming)));
        }

        private void add(Conflict conflict) {
            conflicts.add(conflict);
            requirementIds.addAll(conflict.requirementIds());
            fields.addAll(conflict.fields());
        }

        private Group toGroup() {
            return new Group(conflicts.getFirst(), List.copyOf(conflicts), List.copyOf(requirementIds),
                    Set.copyOf(fields));
        }
    }
}
