package com.digest.agent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class DigestIndexConfiguration {

    @Bean
    public ThreadPoolTaskExecutor digestIndexExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("digest-index-");
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }
}
