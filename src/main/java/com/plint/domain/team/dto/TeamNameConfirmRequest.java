package com.plint.domain.team.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 팀 해체처럼 되돌릴 수 없는 작업 전에 팀 이름을 그대로 입력받음
 */
public record TeamNameConfirmRequest(@NotBlank String name) {
}
