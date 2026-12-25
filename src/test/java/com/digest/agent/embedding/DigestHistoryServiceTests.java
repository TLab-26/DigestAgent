package com.digest.agent.embedding;

import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.DigestChunkRepository;
import com.digest.agent.domain.repository.DigestChunkSearch;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DigestHistoryServiceTests {

    @Test
    void distinguishesStorageFailureFromEmptyHistory() {
        var client = mock(OpenRouterEmbeddingClient.class);
        var repository = mock(DigestChunkRepository.class);
        var service = new DigestHistoryService(client, mock(EmbeddingText.class), repository);
        when(client.embed(List.of("query: релиз"))).thenReturn(List.of(new float[]{1f}));
        when(repository.search(eq(1L), isNull(), isNull(), anyString()))
                .thenThrow(new QueryTimeoutException("storage timeout"));

        var error = assertThrows(EmbeddingOperationException.class,
                () -> service.search(1L, ZoneOffset.UTC, "релиз", null, null));
        assertEquals(EmbeddingOperationException.Code.STORAGE_ERROR, error.getCode());
        assertTrue(error.isRetryable());
    }

    @Test
    void passesScheduleIdToRepositoryWhenScoped() {
        var client = mock(OpenRouterEmbeddingClient.class);
        var repository = mock(DigestChunkRepository.class);
        var service = new DigestHistoryService(client, mock(EmbeddingText.class), repository);
        var from = LocalDate.of(2026, 12, 1);
        var until = LocalDate.of(2026, 12, 8);
        when(client.embed(List.of("query: релиз"))).thenReturn(List.of(new float[]{1f}));
        when(repository.search(eq(1L), eq(Instant.parse("2026-12-01T00:00:00Z")),
                eq(Instant.parse("2026-12-08T00:00:00Z")), anyString(), eq(42L)))
                .thenReturn(new DigestChunkSearch.Result(false, List.of()));

        var result = service.search(1L, ZoneOffset.UTC, "релиз", from, until, 42L);

        assertEquals(HistoryResponse.Status.OK, result.status());
        verify(repository).search(eq(1L), eq(Instant.parse("2026-12-01T00:00:00Z")),
                eq(Instant.parse("2026-12-08T00:00:00Z")), anyString(), eq(42L));
        verify(repository, never()).search(anyLong(), any(), any(), anyString());
    }
}
