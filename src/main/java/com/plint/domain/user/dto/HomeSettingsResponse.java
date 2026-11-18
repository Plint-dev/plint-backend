package com.plint.domain.user.dto;

import java.util.List;

/**
 * 홈 대시보드 칸 구성. 관리자 공지 칸은 항상 마지막 칸에 고정
 *
 * @param widgets   내 칸 (순서대로 3개). 저장한 적 없으면 기본값
 * @param available 고를 수 있는 칸
 */
public record HomeSettingsResponse(List<String> widgets, List<String> available) {
}
