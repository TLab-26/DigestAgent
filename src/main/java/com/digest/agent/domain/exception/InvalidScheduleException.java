package com.digest.agent.domain.exception;

public class InvalidScheduleException extends SchedulerException {
    public InvalidScheduleException(String reason) {
        super("Invalid schedule: " + reason);
    }

    public InvalidScheduleException(Long id, String reason) {
        super("Invalid schedule " + id + ": " + reason);
    }

    public InvalidScheduleException(Long id, String reason, Throwable cause) {
        super("Invalid schedule " + id + ": " + reason, cause);
    }
}
