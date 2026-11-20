package com.digest.agent.domain.exception;

public class InvalidScheduleCronException extends InvalidScheduleException {
    public InvalidScheduleCronException(Long id, String reason) {
        super(id, reason);
    }

    public InvalidScheduleCronException(Long id, String reason, Throwable cause) {
        super(id, reason, cause);
    }
}
