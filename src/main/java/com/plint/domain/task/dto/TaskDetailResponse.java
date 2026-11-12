package com.plint.domain.task.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * @param changedByDecision 결정으로 생긴 갱신안이 적용돼 내용이 바뀐 태스크
 * @param decision          바꾼 결정 (없으면 null)
 * @param periodConfirmed   AI가 예상 일수로 정한 기간이면 false (고치거나 확인하면 true)
 * @param canComplete       연결 PR이 모두 머지됐으면 true (연결 PR이 없어도 true)
 */
public record TaskDetailResponse(Long taskId, String label, String title, String description, String status,
                                 boolean blocked, boolean changedByDecision, Requirement requirement,
                                 Decision decision, TaskPerson assignee, String role, LocalDate startDate,
                                 LocalDate endDate, boolean periodConfirmed, Parent parent, List<Child> children, Github github,
                                 boolean canComplete) {

    public record Requirement(Long requirementId, String label, String text) {
    }

    public record Decision(Long issueId, String label, String title) {
    }

    public record Parent(Long taskId, String label, String title) {
    }

    public record Child(Long taskId, String label, String title, String status, TaskPerson assignee) {
    }

    /**
     * @param branch 가장 최근에 바뀐 연결 PR의 브랜치
     */
    public record Github(boolean connected, String branch, List<PullRequest> pullRequests) {
    }

    /**
     * @param commits GitHub API에서 바로 받음 (저장소 연결 전이거나 받지 못하면 빈 목록)
     */
    public record PullRequest(Long prId, int number, String title, String state, String author, String review,
                              String checks, String url, String linkType, List<Commit> commits) {
    }

    public record Commit(String sha, String message, OffsetDateTime committedAt) {
    }
}
