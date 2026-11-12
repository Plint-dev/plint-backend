package com.plint.domain.requirement.dto;

import java.time.OffsetDateTime;

/**
 * @param versionId 요구사항이 들어간 버전 (그날 생긴 작은 버전, source MANUAL_ADD)
 * @param undoUntil 되돌릴 수 있는 시각 (추가 후 3초)
 */
public record RequirementAddResponse(Long requirementId, String label, Long versionId, String version,
                                     OffsetDateTime undoUntil) {
}
