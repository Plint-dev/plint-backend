package com.plint.domain.github.dto;

/**
 * @param linkType MANUAL
 */
public record PullRequestLinkResponse(Long taskId, Long prId, String linkType) {
}
