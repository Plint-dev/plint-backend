package com.plint.domain.ai.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 오래 걸리는 AI 작업의 진행률 (0~100). 단계 · 묶음이 끝날 때마다 바로 저장해 화면이 몇 %인지 보여 줌.
 * 분석 트랜잭션 밖에서 불러 곧바로 반영되고, 줄어들지 않게 큰 값만 남김
 */
@Component
@RequiredArgsConstructor
public class AiJobProgress {

    private final JdbcClient jdbcClient;

    public void update(Long jobId, int percent) {
        jdbcClient.sql("""
                        UPDATE ai_jobs SET progress = GREATEST(progress, :percent)
                        WHERE ai_job_id = :id AND status = 'RUNNING'
                        """)
                .param("percent", Math.max(0, Math.min(99, percent)))
                .param("id", jobId)
                .update();
    }

    /**
     * 구간 [from, to]의 진행률 알림. 안쪽 진행(0~1)을 그 구간 안의 %로 바꿈
     */
    public java.util.function.DoubleConsumer range(Long jobId, int from, int to) {
        return ratio -> update(jobId, from + (int) Math.round((to - from) * Math.max(0, Math.min(1, ratio))));
    }
}
