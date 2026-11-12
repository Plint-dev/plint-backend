package com.plint.domain.github.dto;

/**
 * @param author        작성자 GitHub 아이디
 * @param suggestedTask 연결 안 된 PR에 추천하는 태스크 (PR 제목 · 브랜치와 요구사항 문장의 임베딩 유사도, 없으면 null)
 */
public record PullRequestResponse(Long prId, int number, String title, String branch, String author, String state,
                                  String review, String checks, String url, boolean linked, SuggestedTask suggestedTask) {

    public record SuggestedTask(Long taskId, String label, String title) {
    }
}
