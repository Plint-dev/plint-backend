package com.plint.domain.issue.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.issue.dto.IssueOptionsResponse;
import com.plint.domain.issue.service.IssueOptionGenerator.Generated;
import com.plint.domain.issue.service.IssueOptionGenerator.Option;
import com.plint.domain.issue.service.IssueOptionGenerator.Perspective;

/**
 * AI 참고 선택지 (issue_options) · 관점별 입장 (issue_perspectives) 저장 · 조회
 */
@Repository
@RequiredArgsConstructor
public class IssueOptionRepository {

    private static final int PAST_DECISIONS = 5;

    private final JdbcClient jdbcClient;

    public record Job(Long jobId, String status) {
    }

    public boolean exists(Long issueId) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM issue_options WHERE issue_id = :id)")
                .param("id", issueId)
                .query(Boolean.class)
                .single();
    }

    public List<IssueOptionsResponse.Perspective> perspectives(Long issueId) {
        return jdbcClient.sql("""
                        SELECT view, position, risk FROM issue_perspectives WHERE issue_id = :id ORDER BY order_no
                        """)
                .param("id", issueId)
                .query((rs, rowNum) -> new IssueOptionsResponse.Perspective(rs.getString("view"),
                        rs.getString("position"), rs.getString("risk")))
                .list();
    }

    public List<IssueOptionsResponse.Item> items(Long issueId) {
        return jdbcClient.sql("""
                        SELECT issue_option_id, order_no, title, pros, cons FROM issue_options
                        WHERE issue_id = :id ORDER BY order_no
                        """)
                .param("id", issueId)
                .query((rs, rowNum) -> new IssueOptionsResponse.Item(rs.getLong("issue_option_id"),
                        String.valueOf((char) ('A' + rs.getInt("order_no") - 1)), rs.getString("title"),
                        strings(rs.getArray("pros")), strings(rs.getArray("cons"))))
                .list();
    }

    /**
     * 이 이슈의 가장 최근 선택지 작업
     */
    public Optional<Job> latestJob(Long issueId) {
        return jdbcClient.sql("""
                        SELECT ai_job_id, status FROM ai_jobs WHERE kind = 'ISSUE_OPTIONS' AND target_id = :id
                        ORDER BY ai_job_id DESC LIMIT 1
                        """)
                .param("id", issueId)
                .query((rs, rowNum) -> new Job(rs.getLong("ai_job_id"), rs.getString("status")))
                .optional();
    }

    /**
     * 같은 요구사항이 걸린 다른 이슈의 결정 (최근 것부터 몇 개). "I-04 승인: 이유" 모양
     */
    public List<String> pastDecisions(Long issueId) {
        return jdbcClient.sql("""
                        SELECT i.issue_no, i.title, d.result, d.reason FROM decisions d
                        JOIN issues i ON i.issue_id = d.issue_id
                        WHERE d.issue_id <> :id AND EXISTS (
                            SELECT 1 FROM issue_requirements mine JOIN issue_requirements other
                                ON other.requirement_id = mine.requirement_id
                            WHERE mine.issue_id = :id AND other.issue_id = d.issue_id)
                        ORDER BY d.decided_at DESC LIMIT :limit
                        """)
                .param("id", issueId)
                .param("limit", PAST_DECISIONS)
                .query((rs, rowNum) -> "I-%02d %s (%s): %s".formatted(rs.getInt("issue_no"), rs.getString("title"),
                        result(rs.getString("result")), rs.getString("reason")))
                .list();
    }

    /**
     * 예전 것을 지우고 새로 저장 (다시 시도로 다시 만들 때도 한 벌만)
     */
    public void replace(Long issueId, Generated generated) {
        jdbcClient.sql("DELETE FROM issue_perspectives WHERE issue_id = :id").param("id", issueId).update();
        jdbcClient.sql("DELETE FROM issue_options WHERE issue_id = :id").param("id", issueId).update();
        for (int i = 0; i < generated.perspectives().size(); i++) {
            Perspective perspective = generated.perspectives().get(i);
            jdbcClient.sql("""
                            INSERT INTO issue_perspectives (issue_id, order_no, view, position, risk)
                            VALUES (:issueId, :orderNo, :view, :position, :risk)
                            """)
                    .param("issueId", issueId)
                    .param("orderNo", i + 1)
                    .param("view", perspective.view())
                    .param("position", perspective.position())
                    .param("risk", perspective.risk())
                    .update();
        }
        for (int i = 0; i < generated.options().size(); i++) {
            Option option = generated.options().get(i);
            jdbcClient.sql("""
                            INSERT INTO issue_options (issue_id, order_no, title, pros, cons)
                            VALUES (:issueId, :orderNo, :title, :pros, :cons)
                            """)
                    .param("issueId", issueId)
                    .param("orderNo", i + 1)
                    .param("title", option.title())
                    .param("pros", option.pros().toArray(String[]::new))
                    .param("cons", option.cons().toArray(String[]::new))
                    .update();
        }
    }

    private static String result(String result) {
        return switch (result) {
            case "APPROVED" -> "승인";
            case "REJECTED" -> "반려";
            default -> "보류";
        };
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
