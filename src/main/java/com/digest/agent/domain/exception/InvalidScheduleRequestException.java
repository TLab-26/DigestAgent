package com.digest.agent.domain.exception;

public class InvalidScheduleRequestException extends InvalidScheduleException {
    public InvalidScheduleRequestException(String reason) {
        super(reason);
    }

    public InvalidScheduleRequestException(Long id, String reason) {
        super(id, reason);
    }
}
