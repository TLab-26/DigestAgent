package com.digest.agent.domain.exception;

public class InvalidScheduleTimezoneException extends InvalidScheduleException {
    public InvalidScheduleTimezoneException(Long id, String reason) {
        super(id, reason);
    }

    public InvalidScheduleTimezoneException(Long id, String reason, Throwable cause) {
        super(id, reason, cause);
    }
}
