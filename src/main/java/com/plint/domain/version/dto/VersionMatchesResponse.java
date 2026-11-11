package com.plint.domain.version.dto;

import java.util.List;

/**
 * 새 버전 확인 항목 (DOC-11)
 *
 * @param from      앞 버전 (예: v2.1)
 * @param to        새 버전 (예: v3)
 * @param remaining 아직 고르지 않은 확인 항목 수
 */
public record VersionMatchesResponse(String from, String to, int remaining, List<Item> items) {

    /**
     * @param label       요구사항 번호 (옛 문장이 있으면 옛 번호)
     * @param matchType   AI 판단 SAME / MODIFIED / ADDED / DELETED
     * @param similarity  유사도 0 ~ 1 (없으면 null)
     * @param needsReview 사람이 확인할 항목인지
     * @param aiChoice    AI가 미리 고른 답 SAME_EDITED / NEW (확인 항목만)
     * @param finalChoice 고른 답 (확인 전 null)
     */
    public record Item(Long matchId, String label, String oldText, String newText, String matchType,
                       Double similarity, boolean needsReview, String aiChoice, String finalChoice) {
    }
}
