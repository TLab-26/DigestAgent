package com.digest.agent.config;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DigestIndexConfigurationTests {

    private final DigestIndexConfiguration configuration = new DigestIndexConfiguration();

    @Test
    void defaultsToFourThreadsWithinConfiguredMaximum() {
        assertEquals(4, configuration.digestIndexExecutor(null, 4, 20).getCorePoolSize());
        assertEquals(2, configuration.digestIndexExecutor(null, 2, 20).getCorePoolSize());
        assertEquals(4, configuration.digestIndexExecutor(null, 8, 20).getCorePoolSize());
    }

    @Test
    void appliesConfiguredPoolSizes() {
        ThreadPoolTaskExecutor executor = configuration.digestIndexExecutor(4, 4, 20);

        assertEquals(4, executor.getCorePoolSize());
        assertEquals(4, executor.getMaxPoolSize());
        assertEquals(20, executor.getQueueCapacity());
        assertEquals("digest-index-", executor.getThreadNamePrefix());
        executor.shutdown();
    }

    @Test
    void rejectsInvalidPoolSizes() {
        assertThrows(IllegalArgumentException.class, () -> configuration.digestIndexExecutor(0, 1, 20));
        assertThrows(IllegalArgumentException.class, () -> configuration.digestIndexExecutor(null, 0, 20));
        assertThrows(IllegalArgumentException.class, () -> configuration.digestIndexExecutor(4, 2, 20));
        assertThrows(IllegalArgumentException.class, () -> configuration.digestIndexExecutor(1, 1, -1));
    }
}
