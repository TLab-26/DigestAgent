package com.digest.agent.embedding;

import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.DigestRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

@Slf4j
@Component
public class DigestIndexWorker {

    private final DigestIndexService digestIndexService;
    private final DigestRepository digestRepository;
    private final OpenRouterEmbeddingClient embeddingClient;
    private final TaskExecutor executor;
    private final int batchSize;
    private final Set<Long> pending = ConcurrentHashMap.newKeySet();
    private long afterId;

    public DigestIndexWorker(DigestIndexService digestIndexService, DigestRepository digestRepository,
                             OpenRouterEmbeddingClient embeddingClient,
                             @Qualifier("digestIndexExecutor") TaskExecutor executor,
                             @Value("${digest.embedding.batch-size}") int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("Размер пачки индексатора должен быть положительным");
        }
        this.digestIndexService = digestIndexService;
        this.digestRepository = digestRepository;
        this.embeddingClient = embeddingClient;
        this.executor = executor;
        this.batchSize = batchSize;
    }

    public boolean submit(Long digestId, Long userId) {
        if (!pending.add(digestId)) {
            return true;
        }
        try {
            executor.execute(() -> index(digestId, userId));
            return true;
        } catch (RejectedExecutionException exception) {
            pending.remove(digestId);
            log.debug("Пул индексации не принял сводку {}, задача будет восстановлена", digestId);
            return false;
        } catch (RuntimeException exception) {
            pending.remove(digestId);
            throw exception;
        }
    }

    @Scheduled(fixedDelayString = "${digest.embedding.poll-delay-ms}")
    public synchronized void checkDigests() {
        try {
            if (!embeddingClient.isAvailable()) {
                return;
            }
            var digests = digestRepository.findPendingIndex(afterId, Instant.now(), batchSize);
            for (var digest : digests) {
                if (!submit(digest.getDigestId(), digest.getUserId())) {
                    return;
                }
                afterId = digest.getDigestId();
            }
            if (digests.size() < batchSize) {
                afterId = 0;
            }
        } catch (DataAccessException exception) {
            log.warn("Не удалось прочитать сводки для индексации: {}", exception.getClass().getSimpleName());
        }
    }

    private void index(Long digestId, Long userId) {
        try {
            if (embeddingClient.isAvailable()) {
                digestIndexService.index(digestId, userId);
            }
        } catch (EmbeddingOperationException exception) {
            log.warn("Индексация сводки {} приостановлена: {}", digestId, exception.getReason());
        } catch (RuntimeException exception) {
            log.error("Не удалось проиндексировать сводку {}: {}", digestId, exception.getClass().getSimpleName());
        } finally {
            pending.remove(digestId);
        }
    }
}
