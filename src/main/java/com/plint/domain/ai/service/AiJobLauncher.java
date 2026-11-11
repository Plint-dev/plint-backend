package com.plint.domain.ai.service;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.plint.global.config.AsyncConfig;

/**
 * AI 작업을 실행기에 넘김. 대기열이 꽉 차 거부되면 작업이 QUEUED에 멈추지 않게 바로 실패로 바꿔
 * 다시 시도(DOC-09 · ISS-05)할 수 있게 함 (기획서 분석이면 버전도 실패로)
 */
@Slf4j
@Component
public class AiJobLauncher {

    static final String REJECTED_MESSAGE = "작업이 많아 지금 처리하지 못했습니다. 잠시 뒤 다시 시도해 주세요.";

    private final Executor executor;
    private final JdbcClient jdbcClient;
    private final TransactionTemplate newTransaction;

    public AiJobLauncher(@Qualifier(AsyncConfig.AI_EXECUTOR) Executor executor, JdbcClient jdbcClient,
                         PlatformTransactionManager transactionManager) {
        this.executor = executor;
        this.jdbcClient = jdbcClient;
        // 작업을 만든 트랜잭션의 커밋 뒤(afterCommit)에 불리므로 실패 처리는 새 트랜잭션으로
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void launch(Long jobId, Runnable task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            log.warn("AI 작업 대기열이 꽉 차 실패로 바꿈: jobId={}", jobId);
            newTransaction.executeWithoutResult(status -> failRejected(jobId));
        }
    }

    private void failRejected(Long jobId) {
        jdbcClient.sql("""
                        UPDATE ai_jobs SET status = 'FAILED', error_message = :message, finished_at = now()
                        WHERE ai_job_id = :id AND status = 'QUEUED'
                        RETURNING CASE WHEN kind IN ('DOC_ANALYZE', 'VERSION_MATCH') THEN target_id END AS version_id
                        """)
                .param("message", REJECTED_MESSAGE)
                .param("id", jobId)
                .query((rs, rowNum) -> rs.getObject("version_id", Long.class))
                .list().stream()
                .filter(versionId -> versionId != null)
                .forEach(versionId -> jdbcClient.sql("""
                                UPDATE document_versions SET status = 'FAILED'
                                WHERE document_version_id = :id AND status = 'ANALYZING'
                                """)
                        .param("id", versionId)
                        .update());
    }
}
