package com.plint.domain.feedback.dto;

/**
 * 앱스토어 앱 검색 결과 (한국 스토어). 고른 appStoreId를 FDB-04로 저장
 */
public record AppSearchResponse(String appStoreId, String name, String developer, String iconUrl) {
}
