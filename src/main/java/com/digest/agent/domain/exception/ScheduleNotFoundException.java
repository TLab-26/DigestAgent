package com.digest.agent.domain.exception;

public class ScheduleNotFoundException extends InvalidScheduleException {
    public ScheduleNotFoundException(Long id) {
        super(id, "not found or not owned by user");
    }
}
