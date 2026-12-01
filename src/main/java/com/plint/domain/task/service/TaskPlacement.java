package com.plint.domain.task.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.plint.domain.task.repository.TaskRepository.Member;

/**
 * AI가 만든 태스크에 담당자 · 날짜를 코드 규칙으로 배치 (주말은 건너뜀).
 * <ol>
 *     <li>그 직무 사람이 없으면 담당자를 비우고 날짜만 첫 작업일부터</li>
 *     <li>같은 요구사항 · 같은 직무 태스크는 앞서 맡은 사람에게 이어서</li>
 *     <li>한 사람의 태스크는 겹치지 않게 앞 태스크 다음 작업일부터 차례로 (이미 맡은 태스크 끝난 뒤부터)</li>
 *     <li>새로 맡길 사람은 가장 먼저 비는 사람, 같으면 이번에 맡은 태스크가 적은 사람</li>
 *     <li>앞 작업(after)이 있으면 그 태스크가 끝난 다음 작업일 이후에 시작 (예: API 연동은 그 API 뒤)</li>
 * </ol>
 * 제외(EXCLUDED) · 지워진 요구사항은 태스크를 만들지 않으므로 여기 들어오지 않음
 */
final class TaskPlacement {

    private TaskPlacement() {
    }

    record Placed(TaskGenerator.Generated task, Long assigneeId, LocalDate startDate, LocalDate endDate) {
    }

    /**
     * @param busyUntil 사람마다 이미 맡은 열린 태스크의 마지막 날
     */
    static List<Placed> place(List<TaskGenerator.Generated> tasks, List<Member> members,
                              Map<Long, LocalDate> busyUntil, LocalDate today) {
        LocalDate firstDay = workday(today.plusDays(1));
        Map<Long, LocalDate> nextFree = new HashMap<>();
        Map<Long, Integer> assigned = new HashMap<>();
        for (Member member : members) {
            LocalDate busy = busyUntil.get(member.userId());
            nextFree.put(member.userId(), busy == null || busy.isBefore(firstDay) ? firstDay : workday(busy.plusDays(1)));
            assigned.put(member.userId(), 0);
        }
        Map<String, Long> continued = new HashMap<>();

        List<Placed> placed = new ArrayList<>();
        for (TaskGenerator.Generated task : tasks) {
            LocalDate earliest = task.after() != null && task.after() >= 0 && task.after() < placed.size()
                    ? workday(placed.get(task.after()).endDate().plusDays(1)) : firstDay;
            String key = task.requirementId() + ":" + task.role();
            Long assigneeId = continued.get(key);
            if (assigneeId == null) {
                assigneeId = members.stream()
                        .filter(member -> member.jobs().contains(task.role()))
                        .map(Member::userId)
                        .min(Comparator.comparing((Long id) -> nextFree.get(id))
                                .thenComparing(assigned::get)
                                .thenComparing(Comparator.naturalOrder()))
                        .orElse(null);
            }
            if (assigneeId == null) {
                placed.add(new Placed(task, null, earliest, plusWorkdays(earliest, task.days() - 1)));
                continue;
            }
            continued.put(key, assigneeId);
            LocalDate free = nextFree.get(assigneeId);
            LocalDate start = free.isBefore(earliest) ? earliest : free;
            LocalDate end = plusWorkdays(start, task.days() - 1);
            nextFree.put(assigneeId, workday(end.plusDays(1)));
            assigned.merge(assigneeId, 1, Integer::sum);
            placed.add(new Placed(task, assigneeId, start, end));
        }
        return placed;
    }

    // 주말이면 다음 월요일
    static LocalDate workday(LocalDate date) {
        LocalDate day = date;
        while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.plusDays(1);
        }
        return day;
    }

    static LocalDate plusWorkdays(LocalDate start, int days) {
        LocalDate day = start;
        for (int i = 0; i < days; i++) {
            day = workday(day.plusDays(1));
        }
        return day;
    }
}
