package com.digest.agent.domain.exception;

import lombok.Getter;

@Getter
public class EmbeddingOperationException extends RuntimeException {

    public enum Code {
        STORAGE_ERROR,
        EMBEDDING_UNAVAILABLE,
        INVALID_EMBEDDING
    }

    private final Code code;
    private final String reason;
    private final boolean retryable;
    private final boolean configurationFailure;

    public EmbeddingOperationException(Code code, String reason, boolean retryable,
                                       boolean configurationFailure, Throwable cause) {
        super(code.name() + ": " + reason, cause);
        this.code = code;
        this.reason = reason;
        this.retryable = retryable;
        this.configurationFailure = configurationFailure;
    }
}
