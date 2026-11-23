package com.digest.agent.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
public class SummaryExecutorConfig {

    @Bean(name = "summaryExecutor", destroyMethod = "shutdown")
    public ThreadPoolExecutor summaryExecutor(
            @Value("${agent.summary.pool.core:1}") int core,
            @Value("${agent.summary.pool.max:2}") int max,
            @Value("${agent.summary.pool.queue:5}") int queue) {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(
                core, max, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queue),
                r -> {
                    Thread t = new Thread(r, "summary-" + counter.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
    }
}