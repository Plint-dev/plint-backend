package com.plint.domain.requirement.dto;

import java.util.List;

/**
 * 이슈를 올릴 때 관련 요구사항 찾기 (ISS-12)
 */
public record RequirementSearchResponse(
        int total,
        List<Item> items
) {

    public record Item(Long requirementId, String label, String text, String section) {
    }
}
