package com.plint.domain.user.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;

/**
 * @param widgets 홈 칸 순서대로 (관리자 공지 칸 빼고 3개, 겹치면 안 됨)
 */
public record HomeSettingsRequest(@NotNull List<String> widgets) {
}
