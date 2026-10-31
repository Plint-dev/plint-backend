package com.plint.domain.auth.dto;

public record EmailCodeSendResponse(
        long expiresInSec
) {
}
