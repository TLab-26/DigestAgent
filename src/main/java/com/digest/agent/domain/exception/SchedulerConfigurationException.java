package com.digest.agent.domain.exception;

public class SchedulerConfigurationException extends SchedulerException {
    public SchedulerConfigurationException(int workers, int queueCapacity) {
        super("Scheduler workers must be positive and queue capacity non-negative; workers=" + workers + ", queueCapacity=" + queueCapacity);
    }
}
