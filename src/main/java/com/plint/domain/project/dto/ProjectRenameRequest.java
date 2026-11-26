package com.plint.domain.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 프로젝트 이름 바꾸기. 앞뒤 공백은 지우고 저장
 */
public record ProjectRenameRequest(@NotBlank @Size(max = 100) String name) {
}
