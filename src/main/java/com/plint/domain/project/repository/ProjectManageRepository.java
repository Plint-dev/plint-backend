package com.plint.domain.project.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 프로젝트 숨김 · 숨김 해제 · 삭제 (soft delete)
 */
@Repository
@RequiredArgsConstructor
public class ProjectManageRepository {

    private final JdbcClient jdbcClient;

    public void setHidden(Long projectId, boolean hidden) {
        jdbcClient.sql("""
                        UPDATE projects SET hidden_at = CASE WHEN :hidden THEN now() END
                        WHERE project_id = :projectId AND deleted_at IS NULL
                        """)
                .param("hidden", hidden)
                .param("projectId", projectId)
                .update();
    }

    public void delete(Long projectId) {
        jdbcClient.sql("UPDATE projects SET deleted_at = now() WHERE project_id = :projectId AND deleted_at IS NULL")
                .param("projectId", projectId)
                .update();
    }
}
