package com.plint.domain.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * @param name 팀원에게 보이는 이름 (앞뒤 공백은 지움)
 */
public record NameUpdateRequest(@NotBlank @Size(max = 50) String name) {
}
