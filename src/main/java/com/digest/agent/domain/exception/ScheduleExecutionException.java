package com.digest.agent.domain.exception;

public class ScheduleExecutionException extends SchedulerException {
    public ScheduleExecutionException(Long id, Throwable cause) {
        super("Failed to execute schedule " + id, cause);
    }
}
