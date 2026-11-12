package com.plint.domain.github.repository;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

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

    public record Listed(Long prId, int number, String title, String branch, String author, String state,
                         String review, String checks, String url, boolean linked) {
    }

    /**
     * @param projectId PR이 들어온 저장소의 프로젝트
     */
    public record Owned(Long prId, Long projectId) {
    }

    public record Suggested(Long taskId, int taskNo, Integer subNo, String title) {
    }

    /**
     * 저장소의 PR (최근 바뀐 것 먼저)
     *
     * @param state 없으면 전부
     */
    public List<Listed> list(Long repoId, boolean unlinkedOnly, String state) {
        return jdbcClient.sql("""
                        SELECT pr.pull_request_id, pr.number, pr.title, pr.branch, pr.author_login, pr.state, pr.review_state,
                               pr.checks_state, pr.url,
                               EXISTS (SELECT 1 FROM task_pull_requests tp WHERE tp.pull_request_id = pr.pull_request_id) AS linked
                        FROM pull_requests pr
                        WHERE pr.github_repo_id = :repoId AND (CAST(:state AS varchar) IS NULL OR pr.state = :state)
                        ORDER BY pr.updated_at DESC, pr.number DESC
                        """)
                .param("repoId", repoId)
                .param("state", state, Types.VARCHAR)
                .query((rs, rowNum) -> new Listed(rs.getLong("pull_request_id"), rs.getInt("number"),
                        rs.getString("title"), rs.getString("branch"), rs.getString("author_login"), rs.getString("state"),
                        rs.getString("review_state"), rs.getString("checks_state"), rs.getString("url"),
                        rs.getBoolean("linked")))
                .list().stream()
                .filter(pr -> !unlinkedOnly || !pr.linked())
                .toList();
    }

    public Optional<Owned> find(Long prId) {
        return jdbcClient.sql("""
                        SELECT pr.pull_request_id, g.project_id FROM pull_requests pr
                        JOIN github_repos g ON g.github_repo_id = pr.github_repo_id
                        WHERE pr.pull_request_id = :id
                        """)
                .param("id", prId)
                .query((rs, rowNum) -> new Owned(rs.getLong(1), rs.getLong(2)))
                .optional();
    }

    /**
     * @return 새로 연결했으면 true (이미 연결돼 있으면 false)
     */
    public boolean linkManual(Long taskId, Long prId) {
        return jdbcClient.sql("""
                        INSERT INTO task_pull_requests (task_id, pull_request_id, link_type) VALUES (:taskId, :prId, 'MANUAL')
                        ON CONFLICT (task_id, pull_request_id) DO NOTHING
                        """)
                .param("taskId", taskId)
                .param("prId", prId)
                .update() > 0;
    }

    public boolean unlink(Long taskId, Long prId) {
        return jdbcClient.sql("DELETE FROM task_pull_requests WHERE task_id = :taskId AND pull_request_id = :prId")
                .param("taskId", taskId)
                .param("prId", prId)
                .update() > 0;
    }

    /**
     * 문장이 가장 가까운 요구사항(최신 분석 버전, 유사도 min 이상)의 열린 태스크 (상위 태스크 먼저, 번호 순)
     */
    public Optional<Suggested> suggest(Long projectId, String embedding, double min) {
        return jdbcClient.sql("""
                        WITH latest AS (
                            SELECT document_version_id FROM document_versions
                            WHERE project_id = :projectId AND status = 'READY' ORDER BY major DESC, minor DESC LIMIT 1
                        ), nearest AS (
                            SELECT rr.requirement_id FROM requirement_revisions rr
                            WHERE rr.document_version_id = (SELECT document_version_id FROM latest)
                              AND rr.embedding IS NOT NULL
                              AND 1 - (rr.embedding <=> CAST(:embedding AS vector)) >= :min
                              AND EXISTS (SELECT 1 FROM tasks t WHERE t.requirement_id = rr.requirement_id
                                          AND t.status IN ('TODO', 'IN_PROGRESS'))
                            ORDER BY rr.embedding <=> CAST(:embedding AS vector) LIMIT 1
                        )
                        SELECT t.task_id, t.task_no, t.sub_no, t.title FROM tasks t
                        WHERE t.requirement_id = (SELECT requirement_id FROM nearest) AND t.status IN ('TODO', 'IN_PROGRESS')
                        ORDER BY t.sub_no NULLS FIRST, t.task_no LIMIT 1
                        """)
                .param("projectId", projectId)
                .param("embedding", embedding)
                .param("min", min)
                .query((rs, rowNum) -> new Suggested(rs.getLong("task_id"), rs.getInt("task_no"),
                        (Integer) rs.getObject("sub_no"), rs.getString("title")))
                .optional();
    }
}
