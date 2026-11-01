package com.plint.domain.document.dto;

import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;

public record AnalyzeResponse(
        Long jobId,
        AiJobKind kind,
        AiJobStatus status
) {
}
