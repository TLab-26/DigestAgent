package com.digest.agent.embedding;

import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.DigestRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.QueryTimeoutException;

import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DigestIndexWorkerTests {

    private final DigestIndexService service = mock(DigestIndexService.class);
    private final DigestRepository repository = mock(DigestRepository.class);
    private final OpenRouterEmbeddingClient client = mock(OpenRouterEmbeddingClient.class);
    private final TaskExecutor executor = mock(TaskExecutor.class);
    private final DigestIndexWorker worker = new DigestIndexWorker(service, repository, client, executor, 1);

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
        var digest = mock(DigestRepository.PendingDigest.class);
        when(digest.getDigestId()).thenReturn(3L);
        when(digest.getUserId()).thenReturn(2L);
        when(repository.findPendingIndex(eq(0L), any(), eq(1))).thenReturn(List.of(digest));
        when(repository.findPendingIndex(eq(3L), any(), eq(1))).thenReturn(List.of());
        doThrow(new RejectedExecutionException()).doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any());

        worker.checkDigests();
        verifyNoInteractions(service);
        worker.checkDigests();
        verify(service).index(3L, 2L);
        worker.checkDigests();
        verify(repository, times(2)).findPendingIndex(eq(0L), any(), eq(1));
        verify(repository).findPendingIndex(eq(3L), any(), eq(1));
    }

    @Test
    void skipsPollWhenProviderPausedAndContinuesAfterStorageError() {
        when(client.isAvailable()).thenReturn(false, true, true);
        when(repository.findPendingIndex(eq(0L), any(), eq(1)))
                .thenThrow(new QueryTimeoutException("test error")).thenReturn(List.of());
        worker.checkDigests();
        verifyNoInteractions(repository, executor);
        assertDoesNotThrow(worker::checkDigests);
        assertDoesNotThrow(worker::checkDigests);
        verify(repository, times(2)).findPendingIndex(eq(0L), any(), eq(1));
    }

    @Test
    void releasesIdWhenExecutorThrowsAnUnexpectedFailure() {
        doThrow(new IllegalStateException()).doNothing().when(executor).execute(any());
        assertThrows(IllegalStateException.class, () -> worker.submit(3L, 2L));
        assertTrue(worker.submit(3L, 2L));
        verify(executor, times(2)).execute(any());
    }
}
