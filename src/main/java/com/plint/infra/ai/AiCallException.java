package com.plint.infra.ai;

/**
 * AI 호출 · 답 읽기 실패
 */
public class AiCallException extends RuntimeException {

    public AiCallException(String message) {
        super(message);
    }

    public AiCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
