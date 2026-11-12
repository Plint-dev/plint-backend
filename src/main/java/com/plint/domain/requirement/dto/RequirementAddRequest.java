package com.plint.domain.requirement.dto;

import java.util.List;

/**
 * @param versionId 최신 버전 ID
 * @param start     원문 위치 (문단마다 줄바꿈으로 이은 글 기준)
 * @param end       원문 위치 (포함하지 않음)
 * @param fields    분야 (POLICY / UX / TECH)
 */
public record RequirementAddRequest(Long versionId, Integer start, Integer end, String text, String reason,
                                    List<String> fields) {
}
