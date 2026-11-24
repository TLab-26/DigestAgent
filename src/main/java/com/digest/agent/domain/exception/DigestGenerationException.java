package com.digest.agent.domain.exception;

public class DigestGenerationException extends RuntimeException {

    public DigestGenerationException(String message) {
        super(message);
    }

    public DigestGenerationException(String message, Throwable cause) {
        super(message, cause);
    }
}
