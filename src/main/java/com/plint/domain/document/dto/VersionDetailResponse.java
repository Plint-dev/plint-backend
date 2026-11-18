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
        String originalFileUrl // 원본 PDF 10분 임시 링크 (붙여넣은 글이면 null)
) {

    /**
     * @param textStart 원문 글자 위치 (확인할 문단이 지워졌으면 null)
     */
    public record ExtractionCheck(int index, String kind, Integer originalPage, Integer textStart, Integer textEnd,
                                  String status) {
    }
}
