package com.plint.domain.matching.dto;

import java.time.YearMonth;

/**
 * 프로젝트 기간 'YYYY-MM'. null = 미정 (시작 · 끝 따로)
 */
public record Period(YearMonth start, YearMonth end) {
}
