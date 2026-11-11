package com.plint.domain.ai.service;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 서버가 꺼지면 실행 중이던 비동기 작업이 사라져 "대기 · 진행 중"에 멈춤.
 * 서버가 켜질 때 그런 작업과 분석 중인 버전을 실패로 바꿔 다시 시작할 수 있게 함 (서버 1대 기준).
 * 켜지는 도중에 들어온 요청의 작업은 살아 있으므로 이번 서버가 시작되기 전에 만든 작업만 대상
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiJobRecovery {

    private static final String STOPPED_MESSAGE = "서버가 다시 시작되어 작업이 멈췄습니다. 다시 시도해 주세요.";

    private final JdbcClient jdbcClient;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void failInterruptedJobs() {
        List<Long> versionIds = jdbcClient.sql("""
                        UPDATE ai_jobs SET status = 'FAILED', error_message = :message, finished_at = now()
                        WHERE status IN ('QUEUED', 'RUNNING') AND created_at < :startedAt
                        RETURNING CASE WHEN kind IN ('DOC_ANALYZE', 'VERSION_MATCH') THEN target_id END AS version_id
                        """)
                .param("message", STOPPED_MESSAGE)
                .param("startedAt", OffsetDateTime.ofInstant(
                        Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime()), ZoneOffset.UTC))
                .query((rs, rowNum) -> rs.getObject("version_id", Long.class))
                .list();
        List<Long> analyzing = versionIds.stream().filter(id -> id != null).toList();
        if (!analyzing.isEmpty()) {
            jdbcClient.sql("UPDATE document_versions SET status = 'FAILED' WHERE document_version_id IN (:ids) AND status = 'ANALYZING'")
                    .param("ids", analyzing)
                    .update();
        }
        if (!versionIds.isEmpty()) {
            log.warn("멈춘 AI 작업 {}건을 실패로 바꿈", versionIds.size());
        }
    }
}
