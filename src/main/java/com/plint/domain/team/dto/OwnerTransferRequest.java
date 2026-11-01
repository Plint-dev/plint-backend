package com.plint.domain.team.dto;

import jakarta.validation.constraints.NotNull;

public record OwnerTransferRequest(
        @NotNull Long memberId // 새 대표. 관리자여야 함
) {
}
