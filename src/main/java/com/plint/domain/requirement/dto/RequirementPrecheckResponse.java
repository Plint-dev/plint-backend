package com.plint.domain.requirement.dto;

/**
 * @param conflict 충돌 여부 (false면 with · reason은 null)
 * @param with     부딪히는 요구사항
 * @param reason   충돌 이유 한 줄
 */
public record RequirementPrecheckResponse(boolean conflict, With with, String reason) {

    public record With(Long requirementId, String label, String text) {
    }

    public static RequirementPrecheckResponse none() {
        return new RequirementPrecheckResponse(false, null, null);
    }
}
