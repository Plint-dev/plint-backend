package com.plint.domain.figma.dto;

import java.util.List;

/**
 * Figma 링크 목록 (FIG-02). 최근 추가한 순
 *
 * @param counts 종류 필터에 붙는 개수 (검색어는 반영, 종류 필터는 반영 안 함)
 */
public record FigmaLinkListResponse(Counts counts, List<FigmaLinkResponse> links) {

    public record Counts(int all, int design, int prototype, int figjam) {
    }
}
