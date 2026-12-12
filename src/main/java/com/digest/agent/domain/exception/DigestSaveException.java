package com.digest.agent.domain.exception;

public class DigestSaveException extends RuntimeException {

    public DigestSaveException(Long scheduleId, Throwable cause) {
        super("Не удалось сохранить сводку расписания " + scheduleId, cause);
    }
}
