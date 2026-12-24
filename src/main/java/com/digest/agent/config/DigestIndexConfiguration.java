package com.digest.agent.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class DigestIndexConfiguration {

    @Bean
    public ThreadPoolTaskExecutor digestIndexExecutor(
            @Value("${digest.embedding.index-pool.core-size}") Integer configuredCoreSize,
            @Value("${digest.embedding.index-pool.max-size}") int maxSize,
            @Value("${digest.embedding.index-pool.queue-capacity}") int queueCapacity) {
        int coreSize = configuredCoreSize == null ? Math.min(4, maxSize) : configuredCoreSize;
        if (coreSize < 1 || maxSize < coreSize || queueCapacity < 0) {
            throw new IllegalArgumentException("Некорректные размеры пула индексации: core=" + coreSize
                    + ", max=" + maxSize + ", queue=" + queueCapacity);
        }
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(coreSize);
        executor.setMaxPoolSize(maxSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("digest-index-");
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }
}
