package com.digest.agent.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class SummaryExecutorConfig {

    @Bean(name = "summaryExecutor")
    public ThreadPoolTaskExecutor summaryExecutor(
            @Value("${agent.summary.pool.core:1}") int core,
            @Value("${agent.summary.pool.max:2}") int max,
            @Value("${agent.summary.pool.queue:50}") int queue,
            @Value("${agent.summary.pool.await-seconds:30}") int awaitSeconds) {

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(core);
        executor.setMaxPoolSize(max);
        executor.setQueueCapacity(queue);
        executor.setThreadNamePrefix("summary-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(awaitSeconds);
        executor.initialize();
        return executor;
    }
}