package com.plint.domain.github.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 프로젝트 GitHub 저장소 (github_repos). 끊어도 행은 남기고 disconnected_at만 채움
 */
@Repository
@RequiredArgsConstructor
public class GithubRepoRepository {

    private final JdbcClient jdbcClient;

    /**
     * @param tokenEnc  끊었으면 null
     * @param secretEnc 끊었으면 null
     */
    public record Row(Long repoId, Long projectId, String owner, String name, String tokenEnc, String secretEnc,
                      Long webhookId, String webhookStatus, OffsetDateTime connectedAt, OffsetDateTime disconnectedAt) {
    }

    private static final String SELECT = """
            SELECT github_repo_id, project_id, owner, name, access_token_enc, webhook_secret_enc, webhook_id,
                   webhook_status, created_at, disconnected_at
            FROM github_repos
            """;

    public Optional<Row> connected(Long projectId) {
        return jdbcClient.sql(SELECT + " WHERE project_id = :projectId AND disconnected_at IS NULL")
                .param("projectId", projectId)
                .query((rs, rowNum) -> row(rs))
                .optional();
    }

    /**
     * 프로젝트에 연결했던 같은 저장소 (끊은 것 포함, 대소문자 무시)
     */
    public Optional<Row> same(Long projectId, String owner, String name) {
        return jdbcClient.sql(SELECT + """
                         WHERE project_id = :projectId AND lower(owner) = lower(:owner) AND lower(name) = lower(:name)
                         ORDER BY github_repo_id DESC LIMIT 1
                        """)
                .param("projectId", projectId)
                .param("owner", owner)
                .param("name", name)
                .query((rs, rowNum) -> row(rs))
                .optional();
    }

    /**
     * 웹훅이 가리키는 연결된 저장소 (대소문자 무시)
     */
    public Optional<Row> connectedByName(String owner, String name) {
        return jdbcClient.sql(SELECT + """
                         WHERE lower(owner) = lower(:owner) AND lower(name) = lower(:name) AND disconnected_at IS NULL
                        """)
                .param("owner", owner)
                .param("name", name)
                .query((rs, rowNum) -> row(rs))
                .list().stream().findFirst();
    }

    public boolean isProjectActive(Long projectId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM projects
                                       WHERE project_id = :projectId AND hidden_at IS NULL AND deleted_at IS NULL)
                        """)
                .param("projectId", projectId)
                .query(Boolean.class)
                .single();
    }

    public Long insert(Long projectId, String owner, String name, String tokenEnc, String secretEnc) {
        return jdbcClient.sql("""
                        INSERT INTO github_repos (project_id, owner, name, access_token_enc, webhook_secret_enc, created_at)
                        VALUES (:projectId, :owner, :name, :token, :secret, now()) RETURNING github_repo_id
                        """)
                .param("projectId", projectId)
                .param("owner", owner)
                .param("name", name)
                .param("token", tokenEnc)
                .param("secret", secretEnc)
                .query(Long.class)
                .single();
    }

    /**
     * 끊었던 같은 저장소를 다시 연결 (받은 PR 기록을 이어 씀)
     */
    public void reconnect(Long repoId, String owner, String name, String tokenEnc, String secretEnc) {
        jdbcClient.sql("""
                        UPDATE github_repos SET owner = :owner, name = :name, access_token_enc = :token,
                                                webhook_secret_enc = :secret, webhook_id = NULL, webhook_status = 'FAILED',
                                                disconnected_at = NULL, created_at = now()
                        WHERE github_repo_id = :id
                        """)
                .param("owner", owner)
                .param("name", name)
                .param("token", tokenEnc)
                .param("secret", secretEnc)
                .param("id", repoId)
                .update();
    }

    public void updateWebhook(Long repoId, Long webhookId) {
        jdbcClient.sql("""
                        UPDATE github_repos SET webhook_id = :webhookId,
                                                webhook_status = CASE WHEN :ok THEN 'OK' ELSE 'FAILED' END
                        WHERE github_repo_id = :id
                        """)
                .param("webhookId", webhookId)
                .param("ok", webhookId != null)
                .param("id", repoId)
                .update();
    }

    public void disconnect(Long repoId) {
        jdbcClient.sql("""
                        UPDATE github_repos SET disconnected_at = now(), access_token_enc = NULL, webhook_secret_enc = NULL,
                                                webhook_id = NULL, webhook_status = 'FAILED'
                        WHERE github_repo_id = :id
                        """)
                .param("id", repoId)
                .update();
    }

    private static Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getLong("github_repo_id"), rs.getLong("project_id"), rs.getString("owner"),
                rs.getString("name"), rs.getString("access_token_enc"), rs.getString("webhook_secret_enc"),
                (Long) rs.getObject("webhook_id"), rs.getString("webhook_status"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("disconnected_at", OffsetDateTime.class));
    }
}
