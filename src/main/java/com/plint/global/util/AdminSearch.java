package com.plint.global.util;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 운영 콘솔 목록 검색 조건 (검색어 일부 일치 · 서울 날짜 기간)
 *
 * @param pattern ILIKE에 넣을 "%검색어%" (ESCAPE '\'), 검색어가 없으면 null
 * @param from    이 시각부터 (from 날짜 0시), 없으면 null
 * @param until   이 시각 전까지 (to 다음 날 0시), 없으면 null
 */
public record AdminSearch(String pattern, OffsetDateTime from, OffsetDateTime until) {

    private static final int MAX_KEYWORD_LENGTH = 100;

    /**
     * @param keyword 비우면 검색어 없음
     * @param from    서울 날짜, 포함
     * @param to      서울 날짜, 포함
     */
    public static AdminSearch of(String keyword, LocalDate from, LocalDate to) {
        String trimmed = keyword == null ? "" : keyword.strip();
        if (trimmed.length() > MAX_KEYWORD_LENGTH) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "검색어는 " + MAX_KEYWORD_LENGTH + "자까지 입력해 주세요.");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "시작일이 종료일보다 늦어요.");
        }
        String pattern = trimmed.isEmpty() ? null : "%" + escapeLike(trimmed) + "%";
        return new AdminSearch(pattern,
                from == null ? null : from.atStartOfDay(KstTime.ZONE).toOffsetDateTime(),
                to == null ? null : to.plusDays(1).atStartOfDay(KstTime.ZONE).toOffsetDateTime());
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
