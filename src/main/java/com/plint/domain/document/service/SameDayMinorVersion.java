package com.plint.domain.document.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.plint.domain.document.entity.DocumentVersion;

/**
 * 작은 버전을 하루(KST) 단위로 묶기. 이슈 결정 · 요구사항 직접 추가가 같은 날 이어지면 오늘 생긴 작은 버전에 계속 반영하고,
 * 그 버전 원문 위치에 기대는 데이터가 생겼으면(안전하지 않으면) 새 작은 버전을 만듦.
 * 호출하는 쪽은 프로젝트 행을 잠근 트랜잭션 안에서 부름 (결정 · 추가 두 건이 겹쳐도 판단과 반영이 한 건씩)
 */
@Component
@RequiredArgsConstructor
public class SameDayMinorVersion {

    private final JdbcClient jdbcClient;

    /**
     * 최신 버전을 이어서 고쳐도 되는지. 버전 행도 잠금
     * <ul>
     *     <li>작은 버전(minor &gt; 0) · 결정 또는 직접 추가로 생김 · READY · 오늘(KST) 만듦</li>
     *     <li>그 버전으로 만든 태스크 갱신안을 적용 · 처리한 적 없음 (다시 만들 때 겹치지 않게)</li>
     *     <li>그 버전에서 나온 이슈 없음 (이슈 인용 위치 · 근거 문장 번호가 그 버전 원문 기준)</li>
     *     <li>재검사 · 팀 규칙 재검사가 대기 · 진행 중 아님 (원문 · 문장 표를 읽는 중)</li>
     * </ul>
     */
    public boolean reusable(DocumentVersion latest) {
        return jdbcClient.sql("""
                        SELECT v.document_version_id FROM document_versions v
                        WHERE v.document_version_id = :versionId
                          AND v.minor > 0
                          AND v.source IN ('DECISION', 'MANUAL_ADD')
                          AND v.status = 'READY'
                          AND (v.created_at AT TIME ZONE 'Asia/Seoul')::date = (now() AT TIME ZONE 'Asia/Seoul')::date
                          AND NOT EXISTS (SELECT 1 FROM task_update_batches b
                                          WHERE b.trigger_version_id = v.document_version_id
                                            AND (b.status <> 'PENDING' OR EXISTS (
                                                SELECT 1 FROM task_update_items i
                                                WHERE i.task_update_batch_id = b.task_update_batch_id
                                                  AND i.status <> 'PENDING')))
                          AND NOT EXISTS (SELECT 1 FROM issues i WHERE i.detected_version_id = v.document_version_id)
                          AND NOT EXISTS (SELECT 1 FROM ai_jobs j
                                          WHERE j.project_id = v.project_id
                                            AND j.kind IN ('REVERIFY', 'RULE_RECHECK')
                                            AND j.status IN ('QUEUED', 'RUNNING'))
                        FOR UPDATE OF v
                        """)
                .param("versionId", latest.getId())
                .query(Long.class)
                .optional()
                .isPresent();
    }

    /**
     * 이어서 고치기 전에, 그 버전으로 만든 적용 전 태스크 갱신안을 지움 (반영 뒤 하루치 변경으로 다시 만듦)
     */
    public void deletePendingTaskUpdates(Long versionId) {
        jdbcClient.sql("DELETE FROM task_update_batches WHERE trigger_version_id = :versionId AND status = 'PENDING'")
                .param("versionId", versionId)
                .update();
    }
}
