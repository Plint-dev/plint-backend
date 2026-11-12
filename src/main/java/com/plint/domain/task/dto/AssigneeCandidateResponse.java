package com.plint.domain.task.dto;

import java.util.List;

/**
 * @param tasksInPeriod   제안 기간에 이미 맡은 열린 태스크 수
 * @param sameRequirement 같은 요구사항의 태스크를 맡고 있는지
 */
public record AssigneeCandidateResponse(Long userId, String name, List<String> jobs, int tasksInPeriod,
                                        boolean sameRequirement) {
}
