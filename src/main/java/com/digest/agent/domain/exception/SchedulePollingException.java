package com.digest.agent.domain.exception;

public class SchedulePollingException extends SchedulerException {
    public SchedulePollingException(long afterId, Throwable cause) {
        super("Could not load due schedules after id " + afterId, cause);
    }
}
