package com.digest.agent.domain.exception;

import java.time.Instant;

public class ScheduleExecutionException extends SchedulerException {
    private final Instant storedNextRunAt;

    public ScheduleExecutionException(Long id, Instant storedNextRunAt, Throwable cause) {
        super("Failed to execute schedule " + id, cause);
        this.storedNextRunAt = storedNextRunAt;
    }

    public Instant getStoredNextRunAt() {
        return storedNextRunAt;
    }
}
