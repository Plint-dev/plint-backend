package com.plint.domain.github.repository;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 웹훅으로 받은 PR (pull_requests) · 태스크 연결 (task_pull_requests)
 */
@Repository
@RequiredArgsConstructor
public class PullRequestRepository {

    private final JdbcClient jdbcClient;

    /**
     * @param state OPEN / MERGED / CLOSED
     */
    public record Incoming(int number, String title, String branch, String author, String state, String url,
                           OffsetDateTime mergedAt) {
    }

    /**
     * 같은 저장소 · 번호면 제목 · 브랜치 · 상태를 바꿈 (리뷰 · 체크 상태는 그대로)
     */
    public Long upsert(Long repoId, Incoming pr) {
        return jdbcClient.sql("""
                        INSERT INTO pull_requests (github_repo_id, number, title, branch, author_login, state, url, merged_at,
                                                   updated_at)
                        VALUES (:repoId, :number, :title, :branch, :author, :state, :url, :mergedAt, now())
                        ON CONFLICT (github_repo_id, number) DO UPDATE SET
                            title = EXCLUDED.title, branch = EXCLUDED.branch, author_login = EXCLUDED.author_login,
                            state = EXCLUDED.state, url = EXCLUDED.url,
                            merged_at = COALESCE(EXCLUDED.merged_at, pull_requests.merged_at), updated_at = now()
                        RETURNING pull_request_id
                        """)
                .param("repoId", repoId)
                .param("number", pr.number())
                .param("title", pr.title())
                .param("branch", pr.branch())
                .param("author", pr.author())
                .param("state", pr.state())
                .param("url", pr.url())
                .param("mergedAt", pr.mergedAt())
                .query(Long.class)
                .single();
    }

    public void updateReview(Long prId, String reviewState) {
        jdbcClient.sql("UPDATE pull_requests SET review_state = :review, updated_at = now() WHERE pull_request_id = :id")
                .param("review", reviewState)
                .param("id", prId)
                .update();
    }

    public void updateChecks(Long repoId, List<Integer> numbers, String checksState) {
        if (numbers.isEmpty()) {
            return;
        }
        jdbcClient.sql("""
                        UPDATE pull_requests SET checks_state = :checks, updated_at = now()
                        WHERE github_repo_id = :repoId AND number IN (:numbers)
                        """)
                .param("checks", checksState)
                .param("repoId", repoId)
                .param("numbers", numbers)
                .update();
    }

    public List<Long> idsByBranch(Long repoId, String branch) {
        return jdbcClient.sql("SELECT pull_request_id FROM pull_requests WHERE github_repo_id = :repoId AND branch = :branch")
                .param("repoId", repoId)
                .param("branch", branch)
                .query(Long.class)
                .list();
    }

    /**
     * 프로젝트에서 번호(T-08 · T-08-1)가 가리키는 태스크
     */
    public List<Long> taskIds(Long projectId, int taskNo, Integer subNo) {
        return jdbcClient.sql("""
                        SELECT task_id FROM tasks
                        WHERE project_id = :projectId AND task_no = :taskNo AND sub_no IS NOT DISTINCT FROM :subNo
                        """)
                .param("projectId", projectId)
                .param("taskNo", taskNo)
                .param("subNo", subNo, Types.INTEGER)
                .query(Long.class)
                .list();
    }

    /**
     * 자동 연결. 이미 연결돼 있으면(직접 연결 포함) 그대로
     */
    public void linkAuto(Long taskId, Long prId) {
        jdbcClient.sql("""
                        INSERT INTO task_pull_requests (task_id, pull_request_id, link_type) VALUES (:taskId, :prId, 'AUTO')
                        ON CONFLICT (task_id, pull_request_id) DO NOTHING
                        """)
                .param("taskId", taskId)
                .param("prId", prId)
                .update();
    }
}
