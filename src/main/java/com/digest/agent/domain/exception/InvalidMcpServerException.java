package com.digest.agent.domain.exception;

public class InvalidMcpServerException extends InvalidScheduleException {
    public InvalidMcpServerException(String reason) {
        super(reason);
    }

    public InvalidMcpServerException(Long id, String reason) {
        super(id, reason);
    }
}
