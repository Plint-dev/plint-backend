package com.plint.domain.aijob.dto;

import java.time.OffsetDateTime;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;
import com.plint.global.util.KstTime;

public record AiJobResponse(
        Long jobId,
        AiJobKind kind,
        AiJobStatus status,
        Long targetId,
        String errorMessage,
        OffsetDateTime finishedAt,
        int progress // 0~100
) {

    public static AiJobResponse from(AiJob job) {
        return new AiJobResponse(job.getId(), job.getKind(), job.getStatus(), job.getTargetId(),
                job.getErrorMessage(), KstTime.toOffset(job.getFinishedAt()), job.getProgress());
    }
}
