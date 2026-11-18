package com.digest.agent.domain.exception;

public class ScheduleSubmissionException extends SchedulerException {
    public ScheduleSubmissionException(Long id, Throwable cause) {
        super("Failed to submit schedule " + id + " to the worker pool", cause);
    }
}
