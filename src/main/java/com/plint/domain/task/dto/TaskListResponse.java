package com.plint.domain.task.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * @param generated       AI 첫 태스크를 만들었는지
 * @param groups          요구사항별 묶음 (요구사항 번호 순, 요구사항 없는 태스크는 맨 뒤 requirement null 묶음)
 * @param unlinkedPrCount 어느 태스크에도 연결 안 된 열린 PR 수
 */
public record TaskListResponse(boolean generated, List<Group> groups, int unlinkedPrCount) {

    /**
     * @param done  완료한 상위 태스크 수
     * @param total 취소를 뺀 상위 태스크 수
     */
    public record Group(Requirement requirement, int done, int total, List<Item> tasks) {
    }

    public record Requirement(Long requirementId, String label, String text) {
    }

    /**
     * @param blocked 연결 요구사항에 결정 대기 이슈가 있음
     * @param periodConfirmed AI가 예상 일수로 정한 기간이면 false (고치거나 확인하면 true)
     * @param mark            NEW / CHANGED / null. 가장 최근에 적용한 갱신안으로 생기거나 바뀐 태스크
     */
    public record Item(Long taskId, String label, String title, String status, boolean blocked, TaskPerson assignee,
                       String role, LocalDate startDate, LocalDate endDate, boolean periodConfirmed, String mark,
                       List<Child> children) {
    }

    public record Child(Long taskId, String label, String title, String status, TaskPerson assignee) {
    }
}
