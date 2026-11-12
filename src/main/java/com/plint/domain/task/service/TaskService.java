package com.plint.domain.task.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.task.dto.TaskCreateRequest;
import com.plint.domain.task.dto.TaskCreateResponse;
import com.plint.domain.task.dto.TaskDetailResponse;
import com.plint.domain.task.dto.TaskListResponse;
import com.plint.domain.task.dto.TaskPerson;
import com.plint.domain.task.dto.TaskUpdateRequest;
import com.plint.domain.task.dto.TaskUpdateResponse;
import com.plint.domain.task.repository.TaskRepository;
import com.plint.domain.task.repository.TaskRepository.NewTask;
import com.plint.domain.task.repository.TaskRepository.Row;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 태스크 목록 (TSK-02) · 추가 (TSK-03) · 상세 (TSK-04) · 수정 (TSK-05). 개발 직무(FRONTEND · BACKEND)만
 */
@Service
@RequiredArgsConstructor
public class TaskService {

    private static final Set<String> STATUSES = Set.of("TODO", "IN_PROGRESS", "DONE", "CANCELED");
    private static final Set<String> ROLES = Set.of("PLANNER", "FRONTEND", "BACKEND", "DESIGN", "QA");
    private static final int TITLE_LIMIT = 200;

    private final TaskRepository taskRepository;
    private final TeamPermission teamPermission;
    private final NotificationRepository notificationRepository;
    private final JdbcClient jdbcClient;

    /**
     * @param statuses TODO / IN_PROGRESS / DONE / CANCELED / BLOCKED(결정 대기 이슈로 막힌 태스크)
     */
    public record ListQuery(boolean mine, List<String> roles, List<String> statuses) {
    }

    /**
     * 상위 태스크 또는 그 세부 태스크 하나라도 필터에 맞으면 상위 태스크를 보여 주고, 세부 태스크는 모두 함께 보여 줌
     */
    @Transactional(readOnly = true)
    public TaskListResponse list(Long userId, Long projectId, ListQuery query) {
        requireDeveloper(userId, projectId);
        for (String role : query.roles()) {
            if (!ROLES.contains(role)) {
                throw invalid("roles는 PLANNER / FRONTEND / BACKEND / DESIGN / QA 중에서 보내 주세요.");
            }
        }
        for (String status : query.statuses()) {
            if (!STATUSES.contains(status) && !"BLOCKED".equals(status)) {
                throw invalid("statuses는 TODO / IN_PROGRESS / DONE / CANCELED / BLOCKED 중에서 보내 주세요.");
            }
        }
        Predicate<Row> filter = row -> (!query.mine() || userId.equals(row.assigneeId()))
                && (query.roles().isEmpty() || query.roles().contains(row.role()))
                && (query.statuses().isEmpty() || query.statuses().contains(row.status())
                || (query.statuses().contains("BLOCKED") && isBlocked(row)));

        List<Row> rows = taskRepository.rows(projectId);
        Map<Long, List<Row>> childrenOf = rows.stream().filter(row -> row.parentId() != null)
                .collect(Collectors.groupingBy(Row::parentId, LinkedHashMap::new, Collectors.toList()));
        Map<Long, List<Row>> byRequirement = new LinkedHashMap<>();
        for (Row row : rows) {
            if (row.parentId() == null) {
                byRequirement.computeIfAbsent(row.requirementId(), k -> new ArrayList<>()).add(row);
            }
        }

        List<TaskListResponse.Group> groups = new ArrayList<>();
        for (TaskRepository.Requirement requirement : taskRepository.requirements(projectId)) {
            group(new TaskListResponse.Requirement(requirement.requirementId(), reqLabel(requirement.reqNo()),
                    requirement.text()), byRequirement.get(requirement.requirementId()), childrenOf, filter, groups);
        }
        group(null, byRequirement.get(null), childrenOf, filter, groups);
        return new TaskListResponse(taskRepository.generated(projectId), groups,
                taskRepository.unlinkedPrCount(projectId));
    }

    /**
     * AI 첫 태스크를 만든 뒤에만. 담당자에게 TASK_ASSIGNED 알림 (본인에게 맡긴 건 알리지 않음)
     */
    @Transactional
    public TaskCreateResponse create(Long userId, Long projectId, TaskCreateRequest request) {
        TeamMembership membership = requireDeveloper(userId, projectId);
        String title = title(request.title());
        validatePeriod(request.startDate(), request.endDate());

        taskRepository.lockProject(projectId);
        if (!taskRepository.generated(projectId)) {
            throw new BusinessException(ErrorCode.TASK_409_NOT_GENERATED);
        }
        Long requirementId = request.requirementId();
        if (request.parentId() != null) {
            Row parent = parentCandidate(request.parentId(), projectId, null);
            if (requirementId != null && !requirementId.equals(parent.requirementId())) {
                throw invalid("세부 태스크는 상위 태스크와 같은 요구사항에 연결됩니다.");
            }
            requirementId = parent.requirementId();
        } else if (requirementId != null && !taskRepository.isLiveRequirement(projectId, requirementId)) {
            throw invalid("이 프로젝트의 요구사항이 아닙니다.");
        }
        String role = role(membership.teamId(), request.assigneeId(), request.role(), null);

        Long taskId = taskRepository.insert(new NewTask(projectId, request.parentId(), requirementId, title,
                blankToNull(request.description()), role, request.assigneeId(), request.startDate(),
                request.endDate(), true, "MANUAL"));
        Row task = taskRepository.find(taskId).orElseThrow();
        notifyAssigned(task, userId);
        return new TaskCreateResponse(taskId, task.label(), isBlocked(task));
    }

    @Transactional(readOnly = true)
    public TaskDetailResponse detail(Long userId, Long taskId) {
        Row task = task(taskId);
        teamPermission.requireAnyJob(userId, task.teamId(), Job.FRONTEND, Job.BACKEND);

        TaskDetailResponse.Requirement requirement = task.requirementId() == null ? null
                : taskRepository.requirements(task.projectId()).stream()
                        .filter(r -> r.requirementId().equals(task.requirementId()))
                        .findFirst()
                        .map(r -> new TaskDetailResponse.Requirement(r.requirementId(), reqLabel(r.reqNo()), r.text()))
                        .orElse(null);
        TaskDetailResponse.Decision decision = taskRepository.changedByDecision(taskId, task.requirementId())
                .map(d -> new TaskDetailResponse.Decision(d.issueId(), "I-%02d".formatted(d.issueNo()), d.title()))
                .orElse(null);
        TaskDetailResponse.Parent parent = task.parentId() == null ? null : taskRepository.find(task.parentId())
                .map(p -> new TaskDetailResponse.Parent(p.taskId(), p.label(), p.title()))
                .orElse(null);
        List<TaskDetailResponse.Child> children = taskRepository.children(taskId).stream()
                .map(c -> new TaskDetailResponse.Child(c.taskId(), c.label(), c.title(), c.status(),
                        TaskPerson.of(c.assigneeId(), c.assigneeName())))
                .toList();
        List<TaskRepository.PullRequest> pullRequests = taskRepository.pullRequests(taskId);
        TaskDetailResponse.Github github = new TaskDetailResponse.Github(
                taskRepository.githubConnected(task.projectId()),
                pullRequests.stream().map(TaskRepository.PullRequest::branch).filter(Objects::nonNull).findFirst()
                        .orElse(null),
                pullRequests.stream()
                        .map(pr -> new TaskDetailResponse.PullRequest(pr.prId(), pr.number(), pr.title(), pr.state(),
                                pr.author(), pr.review(), pr.checks(), pr.url(), pr.linkType(), List.of()))
                        .toList());
        return new TaskDetailResponse(task.taskId(), task.label(), task.title(), task.description(), task.status(),
                isBlocked(task), decision != null, requirement, decision,
                TaskPerson.of(task.assigneeId(), task.assigneeName()), task.role(), task.startDate(), task.endDate(),
                task.periodConfirmed(), parent, children, github, allMerged(pullRequests));
    }

    /**
     * 보낸 칸만 바뀜. 완료는 연결 PR이 모두 머지돼야 하고, 담당자가 바뀌면 새 담당자에게 TASK_ASSIGNED 알림
     */
    @Transactional
    public TaskUpdateResponse update(Long userId, Long taskId, TaskUpdateRequest request) {
        Row task = task(taskId);
        TeamMembership membership = teamPermission.requireAnyJob(userId, task.teamId(), Job.FRONTEND, Job.BACKEND);
        if (request == null || request.isEmpty()) {
            throw invalid("바꿀 항목을 하나 이상 보내 주세요.");
        }
        String status = request.getStatus() == null ? task.status() : request.getStatus();
        if (!STATUSES.contains(status)) {
            throw invalid("status는 TODO / IN_PROGRESS / DONE / CANCELED 중에서 보내 주세요.");
        }
        if ("DONE".equals(status) && !"DONE".equals(task.status()) && !allMerged(taskRepository.pullRequests(taskId))) {
            throw new BusinessException(ErrorCode.TASK_409_PR_NOT_MERGED);
        }
        String title = request.getTitle() == null ? task.title() : title(request.getTitle());
        String description = request.getDescription() == null ? task.description()
                : blankToNull(request.getDescription());
        LocalDate startDate = request.getStartDate() == null ? task.startDate() : request.getStartDate();
        LocalDate endDate = request.getEndDate() == null ? task.endDate() : request.getEndDate();
        validatePeriod(startDate, endDate);

        Long assigneeId = request.getAssigneeId() == null ? task.assigneeId() : request.getAssigneeId();
        boolean assigneeChanged = !Objects.equals(assigneeId, task.assigneeId());
        String role = task.role();
        if (assigneeChanged || request.getRole() != null) {
            role = role(membership.teamId(), assigneeId, request.getRole(), task.role());
        }

        if (request.isParentIdSent() && !Objects.equals(request.getParentId(), task.parentId())) {
            taskRepository.lockProject(task.projectId());
            if (request.getParentId() == null) {
                taskRepository.moveParent(taskId, task.projectId(), null, task.requirementId());
            } else {
                if (!taskRepository.children(taskId).isEmpty()) {
                    throw invalid("세부 태스크가 있는 태스크는 다른 태스크 아래로 옮길 수 없습니다.");
                }
                Row parent = parentCandidate(request.getParentId(), task.projectId(), taskId);
                taskRepository.moveParent(taskId, task.projectId(), parent.taskId(), parent.requirementId());
            }
        }
        taskRepository.update(taskId, status, assigneeId, role, startDate, endDate,
                request.getStartDate() != null || request.getEndDate() != null, title, description);

        Row updated = taskRepository.find(taskId).orElseThrow();
        if (assigneeChanged) {
            notifyAssigned(updated, userId);
        }
        return new TaskUpdateResponse(taskId, updated.label(), updated.title(), updated.status(),
                TaskPerson.of(updated.assigneeId(), updated.assigneeName()), updated.role(), updated.startDate(),
                updated.endDate(), updated.periodConfirmed());
    }

    private void group(TaskListResponse.Requirement requirement, List<Row> parents, Map<Long, List<Row>> childrenOf,
                       Predicate<Row> filter, List<TaskListResponse.Group> groups) {
        if (parents == null) {
            return;
        }
        List<TaskListResponse.Item> items = parents.stream()
                .filter(parent -> filter.test(parent)
                        || childrenOf.getOrDefault(parent.taskId(), List.of()).stream().anyMatch(filter))
                .map(parent -> new TaskListResponse.Item(parent.taskId(), parent.label(), parent.title(),
                        parent.status(), isBlocked(parent), TaskPerson.of(parent.assigneeId(), parent.assigneeName()),
                        parent.role(), parent.startDate(), parent.endDate(), parent.periodConfirmed(), parent.mark(),
                        childrenOf.getOrDefault(parent.taskId(), List.of()).stream()
                                .map(c -> new TaskListResponse.Child(c.taskId(), c.label(), c.title(), c.status(),
                                        TaskPerson.of(c.assigneeId(), c.assigneeName())))
                                .toList()))
                .toList();
        if (items.isEmpty()) {
            return;
        }
        int done = (int) parents.stream().filter(p -> "DONE".equals(p.status())).count();
        int total = (int) parents.stream().filter(p -> !"CANCELED".equals(p.status())).count();
        groups.add(new TaskListResponse.Group(requirement, done, total, items));
    }

    private TeamMembership requireDeveloper(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        return teamPermission.requireAnyJob(userId, membership.teamId(), Job.FRONTEND, Job.BACKEND);
    }

    private Row task(Long taskId) {
        return taskRepository.find(taskId).orElseThrow(() -> new BusinessException(ErrorCode.TASK_404_NOT_FOUND));
    }

    // 상위 태스크가 될 수 있는 태스크: 같은 프로젝트의 상위 태스크 (세부 태스크 아래로는 못 넣음)
    private Row parentCandidate(Long parentId, Long projectId, Long selfId) {
        Row parent = taskRepository.find(parentId)
                .filter(p -> p.projectId().equals(projectId))
                .orElseThrow(() -> invalid("이 프로젝트의 태스크가 아닙니다."));
        if (parent.taskId().equals(selfId)) {
            throw invalid("자기 자신을 상위 태스크로 고를 수 없습니다.");
        }
        if (parent.parentId() != null) {
            throw invalid("세부 태스크 아래에는 세부 태스크를 둘 수 없습니다.");
        }
        return parent;
    }

    /**
     * 담당 직무. 보낸 값이 없으면 담당자 직무가 하나일 때 그 직무, 여러 개면 previous가 그 안에 있을 때만 유지
     */
    private String role(Long teamId, Long assigneeId, String role, String previous) {
        if (role != null && !ROLES.contains(role)) {
            throw invalid("role은 PLANNER / FRONTEND / BACKEND / DESIGN / QA 중에서 보내 주세요.");
        }
        if (assigneeId == null) {
            return role;
        }
        List<String> jobs = jdbcClient.sql("""
                        SELECT j.job FROM team_members tm JOIN team_member_jobs j ON j.team_member_id = tm.team_member_id
                        WHERE tm.team_id = :teamId AND tm.user_id = :userId AND tm.status = 'ACTIVE'
                        """)
                .param("teamId", teamId)
                .param("userId", assigneeId)
                .query(String.class)
                .list();
        boolean member = !jdbcClient
                .sql("SELECT 1 FROM team_members WHERE team_id = :teamId AND user_id = :userId AND status = 'ACTIVE'")
                .param("teamId", teamId)
                .param("userId", assigneeId)
                .query(Integer.class).list().isEmpty();
        if (!member) {
            throw invalid("담당자는 이 팀의 멤버여야 합니다.");
        }
        if (role != null) {
            if (!jobs.contains(role)) {
                throw invalid("담당자의 직무 중에서 담당 직무를 골라 주세요.");
            }
            return role;
        }
        if (jobs.size() == 1) {
            return jobs.getFirst();
        }
        if (previous != null && jobs.contains(previous)) {
            return previous;
        }
        if (jobs.isEmpty()) {
            return null;
        }
        throw new BusinessException(ErrorCode.TASK_400_ROLE_REQUIRED);
    }

    private static boolean isBlocked(Row row) {
        return row.blocked() && ("TODO".equals(row.status()) || "IN_PROGRESS".equals(row.status()));
    }

    private static boolean allMerged(List<TaskRepository.PullRequest> pullRequests) {
        return pullRequests.stream().allMatch(pr -> "MERGED".equals(pr.state()));
    }

    // 본인에게 맡긴 건 알리지 않음
    private void notifyAssigned(Row task, Long actorId) {
        if (task.assigneeId() == null || task.assigneeId().equals(actorId)) {
            return;
        }
        notificationRepository.save(task.assigneeId(), task.teamId(), "TASK_ASSIGNED", Map.of(
                "taskId", task.taskId(), "label", task.label(), "title", task.title(),
                "projectId", task.projectId()));
    }

    private static String title(String value) {
        String title = value == null ? "" : value.trim();
        if (title.isEmpty()) {
            throw invalid("제목을 입력해 주세요.");
        }
        if (title.length() > TITLE_LIMIT) {
            throw invalid("제목은 " + TITLE_LIMIT + "자까지 쓸 수 있어요.");
        }
        return title;
    }

    private static void validatePeriod(LocalDate startDate, LocalDate endDate) {
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            throw invalid("종료일은 시작일 이후로 정해 주세요.");
        }
    }

    private static String reqLabel(int reqNo) {
        return "R-%02d".formatted(reqNo);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
