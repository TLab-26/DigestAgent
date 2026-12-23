package com.digest.agent.embedding;

import com.digest.agent.config.DigestIndexConfiguration;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.DigestRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.QueryTimeoutException;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DigestIndexWorkerTests {

    private final DigestIndexService service = mock(DigestIndexService.class);
    private final DigestRepository repository = mock(DigestRepository.class);
    private final OpenRouterEmbeddingClient client = mock(OpenRouterEmbeddingClient.class);
    private final TaskExecutor executor = mock(TaskExecutor.class);
    private final DigestIndexWorker worker = new DigestIndexWorker(service, repository, client, executor, 1);

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4})
    void limitsConcurrentDigestsAndRecoversOverflowOnNextPoll(int threads) throws Exception {
        when(client.isAvailable()).thenReturn(true);
        var pool = new DigestIndexConfiguration().digestIndexExecutor(threads, threads, 1);
        pool.initialize();
        var runner = new DigestIndexWorker(service, repository, client, pool, 1);
        var started = new CountDownLatch(threads);
        var release = new CountDownLatch(1);
        long queued = threads + 1L;
        long rejected = queued + 1;
        doAnswer(call -> {
            started.countDown();
            release.await();
            return null;
        }).when(service).index(anyLong(), eq(2L));
        try {
            for (long id = 1; id <= threads; id++) {
                assertTrue(runner.submit(id, 2L));
            }
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertTrue(runner.submit(1L, 2L));
            assertTrue(runner.submit(queued, 2L));
            assertFalse(runner.submit(rejected, 2L));
            verify(service, never()).index(queued, 2L);
            verify(service, never()).index(rejected, 2L);

            release.countDown();
            await().atMost(5, TimeUnit.SECONDS)
                    .until(() -> pool.getThreadPoolExecutor().getCompletedTaskCount() == queued);
            var pending = mock(DigestRepository.PendingDigest.class);
            when(pending.getDigestId()).thenReturn(rejected);
            when(pending.getUserId()).thenReturn(2L);
            when(repository.maxDigestId()).thenReturn(rejected);
            when(repository.findPendingIndex(eq(0L), eq(rejected), any(), eq(1))).thenReturn(List.of(pending));
            runner.checkDigests();
            verify(service, timeout(5000)).index(rejected, 2L);
            for (long id = 1; id <= queued; id++) {
                verify(service).index(id, 2L);
            }
            assertEquals(threads, pool.getThreadPoolExecutor().getLargestPoolSize());
        } finally {
            release.countDown();
            pool.destroy();
        }
    }

    @Test
    void coalescesPendingTasksAndCleansUpAfterFailure() {
        when(client.isAvailable()).thenReturn(true);
        assertTrue(worker.submit(1L, 2L));
        assertTrue(worker.submit(1L, 2L));
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(executor).execute(task.capture());
        doThrow(new EmbeddingOperationException(EmbeddingOperationException.Code.EMBEDDING_UNAVAILABLE,
                "HTTP_429", true, true, null)).when(service).index(1L, 2L);
        task.getValue().run();

        assertTrue(worker.submit(1L, 2L));
        verify(executor, times(2)).execute(any());
    }

    @Test
    void resumesAtRejectedDigestAndWrapsAfterLastPage() {
        when(client.isAvailable()).thenReturn(true);
        when(repository.maxDigestId()).thenReturn(4L);
        var digest = mock(DigestRepository.PendingDigest.class);
        when(digest.getDigestId()).thenReturn(3L);
        when(digest.getUserId()).thenReturn(2L);
        when(repository.findPendingIndex(eq(0L), anyLong(), any(), eq(1))).thenReturn(List.of(digest));
        when(repository.findPendingIndex(eq(3L), eq(4L), any(), eq(1))).thenReturn(List.of());
        doThrow(new RejectedExecutionException()).doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any());

        worker.checkDigests();
        verifyNoInteractions(service);
        worker.checkDigests();
        verify(service).index(3L, 2L);
        worker.checkDigests();
        verify(repository, times(2)).findPendingIndex(eq(0L), anyLong(), any(), eq(1));
        verify(repository).findPendingIndex(eq(3L), eq(4L), any(), eq(1));
    }

    @Test
    void startsFromOldIdsAgainEvenWhenNewDigestsKeepArriving() {
        when(client.isAvailable()).thenReturn(true);
        when(repository.maxDigestId()).thenReturn(3L, 10L);
        var last = mock(DigestRepository.PendingDigest.class);
        when(last.getDigestId()).thenReturn(3L);
        when(last.getUserId()).thenReturn(2L);
        when(repository.findPendingIndex(eq(0L), eq(3L), any(), eq(1))).thenReturn(List.of(last));
        var retry = mock(DigestRepository.PendingDigest.class);
        when(retry.getDigestId()).thenReturn(1L);
        when(retry.getUserId()).thenReturn(2L);
        when(repository.findPendingIndex(eq(0L), eq(10L), any(), eq(1))).thenReturn(List.of(retry));
        doAnswer(call -> {
            call.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any());

        worker.checkDigests();
        worker.checkDigests();

        var order = inOrder(service);
        order.verify(service).index(3L, 2L);
        order.verify(service).index(1L, 2L);
    }

    @Test
    void skipsPollWhenProviderPausedAndContinuesAfterStorageError() {
        when(client.isAvailable()).thenReturn(false, true, true);
        when(repository.findPendingIndex(eq(0L), anyLong(), any(), eq(1)))
                .thenThrow(new QueryTimeoutException("test error")).thenReturn(List.of());
        worker.checkDigests();
        verifyNoInteractions(repository, executor);
        assertDoesNotThrow(worker::checkDigests);
        assertDoesNotThrow(worker::checkDigests);
        verify(repository, times(2)).findPendingIndex(eq(0L), anyLong(), any(), eq(1));
    }

    @Test
    void releasesIdWhenExecutorThrowsAnUnexpectedFailure() {
        doThrow(new IllegalStateException()).doNothing().when(executor).execute(any());
        assertThrows(IllegalStateException.class, () -> worker.submit(3L, 2L));
        assertTrue(worker.submit(3L, 2L));
        verify(executor, times(2)).execute(any());
    }
}
