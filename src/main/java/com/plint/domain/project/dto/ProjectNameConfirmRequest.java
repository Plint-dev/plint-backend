package com.plint.domain.project.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 삭제처럼 되돌릴 수 없는 작업 전에 이름을 그대로 입력받음
 */
public record ProjectNameConfirmRequest(@NotBlank String name) {
}
