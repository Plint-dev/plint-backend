package com.plint.domain.ai.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.plint.global.entity.BaseCreatedTimeEntity;

/**
 * 비동기 AI 작업. 프론트엔드는 상태 조회 API로 진행을 확인
 */
@Getter
@Entity
@Table(name = "ai_jobs")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AiJob extends BaseCreatedTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "ai_job_id")
    private Long id;

    @Column(nullable = false)
    private Long projectId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AiJobKind kind;

    private Long targetId; // 작업 대상 (버전 · 이슈 등)

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AiJobStatus status;

    private String errorMessage;

    private LocalDateTime finishedAt;

    // 진행률 0~100 (AiJobProgress가 단계마다 저장, 끝나면 100)
    private int progress;

    public static AiJob queue(Long projectId, AiJobKind kind, Long targetId) {
        AiJob job = new AiJob();
        job.projectId = projectId;
        job.kind = kind;
        job.targetId = targetId;
        job.status = AiJobStatus.QUEUED;
        return job;
    }

    public void start() {
        this.status = AiJobStatus.RUNNING;
    }

    public void finish(LocalDateTime now) {
        this.status = AiJobStatus.DONE;
        this.progress = 100;
        this.finishedAt = now;
    }

    public void fail(String errorMessage, LocalDateTime now) {
        this.status = AiJobStatus.FAILED;
        this.errorMessage = errorMessage;
        this.finishedAt = now;
    }
}
