package com.digest.agent.domain.scheduler;

import com.digest.agent.domain.exception.SchedulerConfigurationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class SchedulerWorkerConfiguration {
    @Bean
    public ThreadPoolTaskExecutor scheduleExecutor(
            @Value("${digest.scheduler.workers:4}") int workers,
            @Value("${digest.scheduler.queue-capacity:32}") int queueCapacity) {
        if (workers < 1 || queueCapacity < 0) {
            throw new SchedulerConfigurationException(workers, queueCapacity);
        }
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(workers);
        executor.setMaxPoolSize(workers);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("schedule-worker-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }
}