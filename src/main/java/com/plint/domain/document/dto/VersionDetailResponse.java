package com.plint.domain.document.dto;

import java.util.List;

import tools.jackson.databind.JsonNode;

import com.plint.domain.document.entity.DocumentVersionStatus;

public record VersionDetailResponse(
        Long versionId,
        String version,
        boolean latest,
        boolean readOnly, // 이전 버전이면 true
        DocumentVersionStatus status,
        List<String> sections, // 최상위 섹션 제목 (원문 순서)
        List<ExtractionCheck> extractionChecks,
        JsonNode content,
        int contentRevision, // 원문이 고쳐진 횟수. 요구사항 직접 추가(REQ-04) 요청에 그대로 보냄
        String originalFileUrl, // 원본 PDF 10분 임시 링크 (붙여넣은 글이면 null)
        Long analysisJobId // 이 버전의 가장 최근 분석 작업 (분석 · 새 버전 매칭 · 재검사, 시작 전이면 null)
) {

    /**
     * @param originalPage PDF 페이지 (붙여넣은 글이면 null)
     * @param textStart    원문 글자 위치 (확인할 문단이 지워졌으면 null)
     * @param status       PENDING / CONFIRMED / EDITED / EXCLUDED(분석에서 뺌: 원문에는 남고 흐리게)
     * @param originalText 붙여넣은 글의 표 항목: 서버가 "키: 값" · " | "로 합치기 전 원래 줄들 (PDF면 null)
     */
    public record ExtractionCheck(int index, String kind, Integer originalPage, Integer textStart, Integer textEnd,
                                  String status, String originalText) {
    }
}
