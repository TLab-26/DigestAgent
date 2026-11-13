package com.digest.agent.domain.exception;

public class MissingScheduleTaskException extends SchedulerException {
    public MissingScheduleTaskException(Long id) {
        super("Cannot execute schedule " + id + ": no ScheduleTask bean configured");
    }
}
