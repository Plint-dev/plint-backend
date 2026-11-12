package com.plint.domain.github.dto;

import java.time.OffsetDateTime;

/**
 * @param connected     연결 여부 (false면 나머지는 null)
 * @param webhookStatus OK / FAILED (웹훅 등록 결과)
 */
public record GithubStatusResponse(boolean connected, String owner, String name, OffsetDateTime connectedAt,
                                   String webhookStatus) {

    public static GithubStatusResponse disconnected() {
        return new GithubStatusResponse(false, null, null, null, null);
    }
}
