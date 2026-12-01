package com.plint.domain.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 기획서 없이 프로젝트 만들기. 앞뒤 공백은 지우고 저장
 */
public record EmptyProjectCreateRequest(@NotBlank @Size(max = 100) String name) {
}
