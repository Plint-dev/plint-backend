package com.plint.domain.notice.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 공지 숨김 · 다시 보이기 (NOTICE-06)
 *
 * @param hidden true면 사용자 화면에서 숨김, false면 다시 보임
 */
public record NoticeHiddenRequest(@NotNull Boolean hidden) {
}
