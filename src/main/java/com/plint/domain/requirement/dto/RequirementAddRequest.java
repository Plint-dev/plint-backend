package com.plint.domain.requirement.dto;

import java.util.List;

/**
 * @param versionId 최신 버전 ID
 * @param start     원문 위치 (문단마다 줄바꿈으로 이은 글 기준)
 * @param end       원문 위치 (포함하지 않음)
 * @param fields    분야 (POLICY / UX / TECH)
 * @param contentRevision 원문을 받은 버전 원문 조회(DOC-04)의 contentRevision. 그 뒤 원문이 고쳐졌으면 409
 */
public record RequirementAddRequest(Long versionId, Integer start, Integer end, String text, String reason,
                                    List<String> fields, Integer contentRevision) {
}
