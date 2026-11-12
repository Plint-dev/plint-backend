package com.plint.domain.task.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.task.dto.AssigneeCandidateResponse;
import com.plint.domain.task.dto.TaskPerson;
import com.plint.domain.task.dto.TaskUpdateApplyRequest;
import com.plint.domain.task.dto.TaskUpdateApplyResponse;
import com.plint.domain.task.dto.TaskUpdateDetailResponse;
import com.plint.domain.task.dto.TaskUpdateItemRequest;
import com.plint.domain.task.dto.TaskUpdateItemResponse;
import com.plint.domain.task.dto.TaskUpdatePendingResponse;
import com.plint.domain.task.dto.TaskUpdateUndoResponse;
import com.plint.domain.task.repository.TaskRepository;
import com.plint.domain.task.repository.TaskRepository.NewTask;
import com.plint.domain.task.repository.TaskRepository.Row;
import com.plint.domain.task.repository.TaskUpdateRepository;
import com.plint.domain.task.repository.TaskUpdateRepository.BatchRow;
import com.plint.domain.task.repository.TaskUpdateRepository.ItemRow;
import com.plint.domain.task.repository.TaskUpdateRepository.Overlap;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 태스크 갱신안 조회 (TSK-06 · 07) · 항목 처리 (TSK-08) · 담당자 후보 (TSK-09) · 적용 (TSK-10) · 실행 취소 (TSK-11).
 * 개발 직무(FRONTEND · BACKEND)만. 확인 종류는 저장하지 않고 태스크 상태로 계산하되, 처리를 고르면 그때의 종류를
 * 항목 제안값에 함께 남겨 미루기 등으로 기간이 바뀌어도 확인 목록에서 빠지지 않게 함
 */
@Service
@RequiredArgsConstructor
public class TaskUpdateService {

    public static final long UNDO_SECONDS = 5;

    static final String ACTION = "action";
    static final String REVIEW_KIND = "reviewKind";
    static final String UNDO = "undo";

    private static final Set<String> ROLES = Set.of("PLANNER", "FRONTEND", "BACKEND", "DESIGN", "QA");
    private static final Map<String, Set<String>> ACTIONS = Map.of(
            "IN_PROGRESS", Set.of("CHECKED", "KEEP"),
            "DONE_IMPACT", Set.of("CHECKED", "KEEP", "REWORK"),
            "NO_ASSIGNEE", Set.of("CHECKED"),
            "SCHEDULE_CONFLICT", Set.of("POSTPONE", "KEEP_OVERLAP"));
    private static final Set<String> EDITABLE = Set.of("title", "description", "role", "assigneeId", "startDate",
            "endDate");
    private static final Set<String> HIDDEN = Set.of(ACTION, REVIEW_KIND, UNDO, "before");
    private static final int TITLE_LIMIT = 200;
    private static final int CANDIDATE_LIMIT = 3;

    private final TaskRepository taskRepository;
    private final TaskUpdateRepository taskUpdateRepository;
    private final TeamPermission teamPermission;

    /**
     * 확인 종류 계산 결과
     *
     * @param kind 바로 적용되는 항목이면 null
     */
    private record Review(String kind, Row task, Overlap overlap) {
    }

    @Transactional(readOnly = true)
    public TaskUpdatePendingResponse pending(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        teamPermission.requireAnyJob(userId, membership.teamId(), Job.FRONTEND, Job.BACKEND);

        TaskUpdatePendingResponse.Pending pending = taskUpdateRepository.oldestPending(projectId)
                .map(batch -> new TaskUpdatePendingResponse.Pending(batch.batchId(), batch.triggerType(),
                        batch.version(), counts(taskUpdateRepository.items(batch.batchId()).stream()
                        .filter(item -> "PENDING".equals(item.status())).toList())))
                .orElse(null);
        TaskUpdatePendingResponse.Skipped skipped = taskUpdateRepository.latestWithSkipped(projectId)
                .map(batchId -> new TaskUpdatePendingResponse.Skipped((int) taskUpdateRepository.items(batchId).stream()
                        .filter(item -> "SKIPPED".equals(item.status())).count(), batchId))
                .orElse(new TaskUpdatePendingResponse.Skipped(0, null));
        return new TaskUpdatePendingResponse(pending, taskUpdateRepository.generating(projectId), skipped);
    }

    @Transactional(readOnly = true)
    public TaskUpdateDetailResponse detail(Long userId, Long batchId) {
        BatchRow batch = batch(userId, batchId);
        List<ItemRow> items = taskUpdateRepository.items(batchId);
        Map<Long, TaskUpdateDetailResponse.Requirement> requirements = taskRepository.requirements(batch.projectId())
                .stream()
                .collect(Collectors.toMap(TaskRepository.Requirement::requirementId,
                        r -> new TaskUpdateDetailResponse.Requirement(r.requirementId(),
                                "R-%02d".formatted(r.reqNo()), r.text())));

        List<TaskUpdateDetailResponse.Review> needsReview = new ArrayList<>();
        Map<Long, List<TaskUpdateDetailResponse.AutoItem>> autoByRequirement = new LinkedHashMap<>();
        int remaining = 0;
        for (ItemRow item : items) {
            Review review = review(batch.projectId(), item);
            if (review.kind() == null) {
                autoByRequirement.computeIfAbsent(item.requirementId(), k -> new ArrayList<>())
                        .add(autoItem(item, review.task()));
                continue;
            }
            if (isUnchecked(item)) {
                remaining++;
            }
            needsReview.add(reviewItem(item, review, requirements.get(item.requirementId())));
        }
        List<TaskUpdateDetailResponse.AutoGroup> auto = autoByRequirement.entrySet().stream()
                .map(e -> new TaskUpdateDetailResponse.AutoGroup(
                        e.getKey() == null ? null : requirements.get(e.getKey()), e.getValue()))
                .toList();
        return new TaskUpdateDetailResponse(batchId, batch.status(), batch.triggerType(), batch.version(), remaining,
                needsReview, auto);
    }

    /**
     * 처리를 고르거나 제안값을 고침. EXCLUDE는 항목을 SKIPPED로, INCLUDE는 다시 PENDING으로
     */
    @Transactional
    public TaskUpdateItemResponse handle(Long userId, Long itemId, TaskUpdateItemRequest request) {
        ItemRow item = item(itemId);
        BatchRow batch = batch(userId, item.batchId());
        taskRepository.lockProject(batch.projectId());
        item = item(itemId);
        if ("APPLIED".equals(item.status()) || "APPLIED".equals(batch.status())) {
            throw new BusinessException(ErrorCode.TASK_409_BATCH_APPLIED);
        }
        if (request == null || (request.action() == null && (request.proposed() == null
                || request.proposed().isEmpty()))) {
            throw invalid("action이나 proposed를 보내 주세요.");
        }

        Map<String, Object> proposed = new LinkedHashMap<>(item.proposed());
        if (request.proposed() != null && !request.proposed().isEmpty()) {
            edit(batch, item, proposed, request.proposed());
        }
        String status = item.status();
        String action = request.action();
        if ("EXCLUDE".equals(action)) {
            status = "SKIPPED";
        } else if ("INCLUDE".equals(action)) {
            status = "PENDING";
        } else if (action != null) {
            Review review = review(batch.projectId(), item);
            if (review.kind() == null || !ACTIONS.get(review.kind()).contains(action)) {
                throw invalid(review.kind() == null ? "바로 적용되는 항목은 EXCLUDE · INCLUDE만 고를 수 있습니다."
                        : review.kind() + " 항목은 " + String.join(" / ", ACTIONS.get(review.kind()).stream().sorted()
                        .toList()) + " 중에서 골라 주세요.");
            }
            if ("REWORK".equals(action) && !"MODIFY".equals(item.changeType())) {
                throw invalid("재작업은 수정 항목에서만 고를 수 있습니다.");
            }
            if ("POSTPONE".equals(action) && !sentPeriod(request.proposed()) && review.overlap() != null) {
                LocalDate[] period = period(proposed);
                LocalDate[] postponed = postpone(period, review.overlap());
                proposed.put("startDate", postponed[0].toString());
                proposed.put("endDate", postponed[1].toString());
            }
            proposed.put(ACTION, action);
            proposed.put(REVIEW_KIND, review.kind());
        }
        taskUpdateRepository.updateItem(itemId, item.taskId(), proposed, status);

        int remaining = (int) taskUpdateRepository.items(batch.batchId()).stream()
                .filter(this::isUnchecked)
                .filter(i -> review(batch.projectId(), i).kind() != null)
                .count();
        return new TaskUpdateItemResponse(itemId, status, (String) proposed.get(ACTION), visible(proposed), remaining);
    }

    /**
     * 담당자가 없는 새 태스크(ADD)의 담당자 후보 최대 3명: 직무가 맞고, 기간 안 태스크가 적고, 같은 요구사항을 맡은 사람 순
     */
    @Transactional(readOnly = true)
    public List<AssigneeCandidateResponse> candidates(Long userId, Long itemId) {
        ItemRow item = item(itemId);
        BatchRow batch = batch(userId, item.batchId());
        if (!"ADD".equals(item.changeType())) {
            throw invalid("담당자 후보는 추가 항목에서만 볼 수 있습니다.");
        }
        LocalDate[] period = period(item.proposed());
        return taskUpdateRepository.candidates(batch.projectId(), (String) item.proposed().get("role"),
                        item.requirementId(), period[0], period[1]).stream()
                .sorted(Comparator.comparingInt(TaskUpdateRepository.Candidate::tasksInPeriod)
                        .thenComparing(c -> !c.sameRequirement()))
                .limit(CANDIDATE_LIMIT)
                .map(c -> new AssigneeCandidateResponse(c.userId(), c.name(), c.jobs(), c.tasksInPeriod(),
                        c.sameRequirement()))
                .toList();
    }

    /**
     * PENDING 항목을 태스크에 적용. 추가는 태스크를 만들고, 수정은 제목 · 내용을 바꾸고, 삭제는 CANCELED로.
     * 되돌릴 값은 항목에 남기고 알림은 5초 뒤 TaskUpdateNotifyJob이 보냄
     */
    @Transactional
    public TaskUpdateApplyResponse apply(Long userId, Long batchId, TaskUpdateApplyRequest request) {
        batch(userId, batchId);
        BatchRow batch = taskUpdateRepository.lockBatch(batchId).orElseThrow();
        taskRepository.lockProject(batch.projectId());
        if ("APPLIED".equals(batch.status())) {
            throw new BusinessException(ErrorCode.TASK_409_BATCH_APPLIED);
        }
        List<ItemRow> items = taskUpdateRepository.items(batchId);
        List<ItemRow> targets = items.stream().filter(item -> "PENDING".equals(item.status())).toList();
        if (targets.isEmpty()) {
            throw new BusinessException(ErrorCode.TASK_409_BATCH_APPLIED, "적용할 항목이 없습니다.");
        }
        boolean force = request != null && Boolean.TRUE.equals(request.force());
        if (!force && targets.stream().anyMatch(item -> isUnchecked(item)
                && review(batch.projectId(), item).kind() != null)) {
            throw new BusinessException(ErrorCode.TASK_409_CHECKS_REMAINING);
        }

        // 앞서 적용한 항목의 되돌릴 값은 이제 쓰지 않음
        for (ItemRow item : items) {
            if ("APPLIED".equals(item.status()) && item.proposed().containsKey(UNDO)) {
                Map<String, Object> proposed = new LinkedHashMap<>(item.proposed());
                proposed.remove(UNDO);
                taskUpdateRepository.updateItem(item.itemId(), item.taskId(), proposed, item.status());
            }
        }

        OffsetDateTime now = OffsetDateTime.now(KstTime.ZONE).truncatedTo(ChronoUnit.MICROS);
        for (ItemRow item : targets) {
            applyItem(batch, item, userId);
        }
        boolean skippedLeft = items.stream().anyMatch(item -> "SKIPPED".equals(item.status()));
        String status = skippedLeft ? "PARTIAL" : "APPLIED";
        taskUpdateRepository.updateBatch(batchId, status, now, null);
        int skipped = (int) items.stream().filter(item -> "SKIPPED".equals(item.status())).count();
        return new TaskUpdateApplyResponse(batchId, status, counts(targets), skipped, now.plusSeconds(UNDO_SECONDS));
    }

    /**
     * 적용하고 5초 안에만, 알림을 보내기 전에만. 이번에 적용한 항목을 되돌리고 다시 PENDING으로
     */
    @Transactional
    public TaskUpdateUndoResponse undo(Long userId, Long batchId) {
        batch(userId, batchId);
        BatchRow batch = taskUpdateRepository.lockBatch(batchId).orElseThrow();
        taskRepository.lockProject(batch.projectId());
        if (batch.appliedAt() == null || batch.notifiedAt() != null
                || OffsetDateTime.now().isAfter(batch.appliedAt().plusSeconds(UNDO_SECONDS))) {
            throw new BusinessException(ErrorCode.TASK_409_UNDO_EXPIRED);
        }
        List<ItemRow> items = taskUpdateRepository.items(batchId);
        OffsetDateTime previousAppliedAt = null;
        for (ItemRow item : items) {
            if (!"APPLIED".equals(item.status()) || !(item.proposed().get(UNDO) instanceof Map<?, ?> undo)) {
                continue;
            }
            Long taskId = item.taskId();
            if (undo.get("created") instanceof Number created) {
                taskUpdateRepository.deleteTask(created.longValue());
                if ("ADD".equals(item.changeType())) {
                    taskId = null;
                }
            }
            if (undo.containsKey("status") && item.taskId() != null) {
                taskUpdateRepository.restoreTask(item.taskId(), (String) undo.get("title"),
                        (String) undo.get("description"), (String) undo.get("status"));
            }
            if (undo.get("previousAppliedAt") instanceof String previous) {
                previousAppliedAt = OffsetDateTime.parse(previous);
            }
            Map<String, Object> proposed = new LinkedHashMap<>(item.proposed());
            proposed.remove(UNDO);
            taskUpdateRepository.updateItem(item.itemId(), taskId, proposed, "PENDING");
        }
        boolean appliedLeft = taskUpdateRepository.items(batchId).stream()
                .anyMatch(item -> "APPLIED".equals(item.status()));
        if (appliedLeft) {
            // 앞서 적용한 항목은 이미 알렸으므로 알림 보냄으로 둠
            taskUpdateRepository.updateBatch(batchId, "PARTIAL", previousAppliedAt, OffsetDateTime.now());
            return new TaskUpdateUndoResponse(batchId, "PARTIAL");
        }
        taskUpdateRepository.updateBatch(batchId, "PENDING", null, null);
        return new TaskUpdateUndoResponse(batchId, "PENDING");
    }

    private void applyItem(BatchRow batch, ItemRow item, Long userId) {
        Map<String, Object> proposed = new LinkedHashMap<>(item.proposed());
        String action = (String) proposed.get(ACTION);
        Map<String, Object> undo = new LinkedHashMap<>();
        undo.put("appliedBy", userId);
        if (batch.appliedAt() != null) {
            undo.put("previousAppliedAt", batch.appliedAt().toString());
        }
        Long taskId = item.taskId();
        Row task = taskId == null ? null : taskRepository.find(taskId).orElse(null);
        if ("ADD".equals(item.changeType())) {
            LocalDate[] period = period(proposed);
            taskId = taskRepository.insert(new NewTask(batch.projectId(), null, item.requirementId(),
                    (String) proposed.get("title"), (String) proposed.get("description"),
                    (String) proposed.get("role"), toLong(proposed.get("assigneeId")), period[0], period[1], false,
                    "UPDATE"));
            undo.put("created", taskId);
        } else if (task != null && !"KEEP".equals(action)) {
            if ("REWORK".equals(action)) {
                Long created = taskRepository.insert(new NewTask(batch.projectId(), null, task.requirementId(),
                        Objects.requireNonNullElse((String) proposed.get("title"), task.title()),
                        (String) proposed.get("description"), task.role(), task.assigneeId(), null, null, false,
                        "REWORK"));
                undo.put("created", created);
            } else {
                undo.put("title", task.title());
                undo.put("description", task.description());
                undo.put("status", task.status());
                if ("DELETE".equals(item.changeType())) {
                    taskUpdateRepository.restoreTask(taskId, task.title(), task.description(), "CANCELED");
                } else {
                    taskUpdateRepository.restoreTask(taskId,
                            Objects.requireNonNullElse((String) proposed.get("title"), task.title()),
                            proposed.containsKey("description") ? (String) proposed.get("description")
                                    : task.description(), task.status());
                }
            }
        }
        proposed.put(UNDO, undo);
        taskUpdateRepository.updateItem(item.itemId(), taskId, proposed, "APPLIED");
    }

    // 보낸 제안값 검사 후 반영 (추가: 모든 칸, 수정: 제목 · 내용, 삭제: 고칠 수 없음)
    private void edit(BatchRow batch, ItemRow item, Map<String, Object> proposed, Map<String, Object> sent) {
        for (String key : sent.keySet()) {
            if (!EDITABLE.contains(key)) {
                throw invalid("proposed는 title · description · role · assigneeId · startDate · endDate만 보낼 수 있습니다.");
            }
            boolean allowed = "ADD".equals(item.changeType())
                    || ("MODIFY".equals(item.changeType()) && ("title".equals(key) || "description".equals(key)));
            if (!allowed) {
                throw invalid(item.changeType() + " 항목은 " + key + "를 고칠 수 없습니다.");
            }
        }
        if (sent.containsKey("title")) {
            String title = sent.get("title") instanceof String s ? s.strip() : "";
            if (title.isEmpty()) {
                throw invalid("제목을 입력해 주세요.");
            }
            if (title.length() > TITLE_LIMIT) {
                throw invalid("제목은 " + TITLE_LIMIT + "자까지 쓸 수 있어요.");
            }
            proposed.put("title", title);
        }
        if (sent.containsKey("description")) {
            Object description = sent.get("description");
            proposed.put("description", description instanceof String s && !s.isBlank() ? s.strip() : null);
        }
        if (sent.containsKey("role")) {
            Object role = sent.get("role");
            if (role != null && !(role instanceof String s && ROLES.contains(s))) {
                throw invalid("role은 PLANNER / FRONTEND / BACKEND / DESIGN / QA 중에서 보내 주세요.");
            }
            proposed.put("role", role);
        }
        if (sent.containsKey("assigneeId")) {
            Long assigneeId = toLong(sent.get("assigneeId"));
            if (sent.get("assigneeId") != null && assigneeId == null) {
                throw invalid("assigneeId는 숫자로 보내 주세요.");
            }
            proposed.put("assigneeId", assigneeId);
        }
        if (sent.containsKey("startDate")) {
            proposed.put("startDate", date(sent.get("startDate")));
        }
        if (sent.containsKey("endDate")) {
            proposed.put("endDate", date(sent.get("endDate")));
        }
        LocalDate[] period = period(proposed);
        if ((period[0] == null) != (period[1] == null)) {
            throw invalid("시작일과 종료일을 함께 정해 주세요.");
        }
        if (period[0] != null && period[1].isBefore(period[0])) {
            throw invalid("종료일은 시작일 이후로 정해 주세요.");
        }
        Long assigneeId = toLong(proposed.get("assigneeId"));
        if (assigneeId != null) {
            TaskRepository.Member member = taskRepository.members(batch.projectId()).stream()
                    .filter(m -> m.userId().equals(assigneeId))
                    .findFirst()
                    .orElseThrow(() -> invalid("담당자는 이 팀의 멤버여야 합니다."));
            String role = (String) proposed.get("role");
            if (!member.jobs().isEmpty() && (role == null || !member.jobs().contains(role))) {
                if (member.jobs().size() != 1) {
                    throw new BusinessException(ErrorCode.TASK_400_ROLE_REQUIRED);
                }
                proposed.put("role", member.jobs().iterator().next());
            }
        }
    }

    /**
     * 확인 종류: 수정 · 삭제 대상이 진행 중이면 IN_PROGRESS, 완료면 DONE_IMPACT. 추가 항목은 담당자가 없으면 NO_ASSIGNEE,
     * 담당자의 열린 태스크와 기간이 겹치면 SCHEDULE_CONFLICT. 처리를 이미 골랐으면 그때의 종류
     */
    private Review review(Long projectId, ItemRow item) {
        Row task = item.taskId() == null ? null : taskRepository.find(item.taskId()).orElse(null);
        String stored = (String) item.proposed().get(REVIEW_KIND);
        LocalDate[] period = period(item.proposed());
        Long assigneeId = toLong(item.proposed().get("assigneeId"));
        if (!"ADD".equals(item.changeType())) {
            if (stored != null) {
                return new Review(stored, task, null);
            }
            String status = task == null ? null : task.status();
            String kind = "IN_PROGRESS".equals(status) ? "IN_PROGRESS" : "DONE".equals(status) ? "DONE_IMPACT" : null;
            return new Review(kind, task, null);
        }
        Overlap overlap = null;
        if (assigneeId != null && period[0] != null && !"APPLIED".equals(item.status())) {
            overlap = taskUpdateRepository.overlap(projectId, assigneeId, period[0], period[1]).orElse(null);
        }
        if (stored != null) {
            return new Review(stored, null, "SCHEDULE_CONFLICT".equals(stored) ? overlap : null);
        }
        if (assigneeId == null) {
            return new Review("NO_ASSIGNEE", null, null);
        }
        return new Review(overlap == null ? null : "SCHEDULE_CONFLICT", null, overlap);
    }

    private TaskUpdateDetailResponse.Review reviewItem(ItemRow item, Review review,
                                                       TaskUpdateDetailResponse.Requirement requirement) {
        Row task = review.task();
        TaskUpdateDetailResponse.Task taskView = task == null ? null : new TaskUpdateDetailResponse.Task(
                task.taskId(), task.label(), task.title(), task.status(),
                TaskPerson.of(task.assigneeId(), task.assigneeName()));
        Overlap overlap = review.overlap();
        TaskUpdateDetailResponse.Conflict conflict = overlap == null ? null : new TaskUpdateDetailResponse.Conflict(
                overlap.taskId(), overlap.label(), overlap.title(), overlap.from(), overlap.to());
        TaskUpdateDetailResponse.Period postponeTo = null;
        if (overlap != null) {
            LocalDate[] postponed = postpone(period(item.proposed()), overlap);
            postponeTo = new TaskUpdateDetailResponse.Period(postponed[0], postponed[1]);
        }
        return new TaskUpdateDetailResponse.Review(item.itemId(), review.kind(), item.changeType(), requirement,
                taskView, visible(item.proposed()), conflict, postponeTo, (String) item.proposed().get(ACTION),
                item.status());
    }

    private static TaskUpdateDetailResponse.AutoItem autoItem(ItemRow item, Row task) {
        Map<String, Object> proposed = item.proposed();
        String before = task == null ? null
                : proposed.get("before") instanceof Map<?, ?> b && b.get("title") instanceof String t ? t
                : task.title();
        String title = (String) proposed.get("title");
        String after = "DELETE".equals(item.changeType()) ? null
                : title != null ? title : task == null ? null : task.title();
        return new TaskUpdateDetailResponse.AutoItem(item.itemId(), item.changeType(),
                task == null || "ADD".equals(item.changeType()) ? null : task.label(),
                "ADD".equals(item.changeType()) ? null : before, after, visible(proposed), item.status());
    }

    // 겹치는 태스크가 끝난 다음 날부터 같은 길이로
    private static LocalDate[] postpone(LocalDate[] period, Overlap overlap) {
        long days = period[0] == null ? 0 : ChronoUnit.DAYS.between(period[0], period[1]);
        LocalDate from = overlap.to().plusDays(1);
        return new LocalDate[]{from, from.plusDays(days)};
    }

    private boolean isUnchecked(ItemRow item) {
        return "PENDING".equals(item.status()) && item.proposed().get(ACTION) == null;
    }

    private static TaskUpdatePendingResponse.Counts counts(List<ItemRow> items) {
        Map<String, Long> byType = items.stream()
                .collect(Collectors.groupingBy(ItemRow::changeType, Collectors.counting()));
        return new TaskUpdatePendingResponse.Counts(byType.getOrDefault("ADD", 0L).intValue(),
                byType.getOrDefault("MODIFY", 0L).intValue(), byType.getOrDefault("DELETE", 0L).intValue());
    }

    private static Map<String, Object> visible(Map<String, Object> proposed) {
        Map<String, Object> visible = new LinkedHashMap<>(proposed);
        visible.keySet().removeAll(HIDDEN);
        return visible;
    }

    private static boolean sentPeriod(Map<String, Object> sent) {
        return sent != null && (sent.containsKey("startDate") || sent.containsKey("endDate"));
    }

    private static LocalDate[] period(Map<String, Object> proposed) {
        return new LocalDate[]{parse(proposed.get("startDate")), parse(proposed.get("endDate"))};
    }

    private static LocalDate parse(Object value) {
        return value instanceof String s ? LocalDate.parse(s) : null;
    }

    private static String date(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(String.valueOf(value)).toString();
        } catch (DateTimeParseException e) {
            throw invalid("날짜는 2026-11-03 모양으로 보내 주세요.");
        }
    }

    private static Long toLong(Object value) {
        return value instanceof Number n ? Long.valueOf(n.longValue()) : null;
    }

    private BatchRow batch(Long userId, Long batchId) {
        BatchRow batch = taskUpdateRepository.findBatch(batchId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TASK_404_BATCH_NOT_FOUND));
        teamPermission.requireAnyJob(userId, batch.teamId(), Job.FRONTEND, Job.BACKEND);
        return batch;
    }

    private ItemRow item(Long itemId) {
        return taskUpdateRepository.findItem(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TASK_404_ITEM_NOT_FOUND));
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
