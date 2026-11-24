package com.digest.agent.harness.tools;

import com.digest.agent.domain.exception.DigestGenerationException;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.embedding.DigestHistoryService;
import com.digest.agent.service.DigestGenerationService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DigestAgentToolsTests {

    private final DigestHistoryService historyService = mock(DigestHistoryService.class);
    private final DigestGenerationService generationService = mock(DigestGenerationService.class);
    private final DigestAgentTools tools = new DigestAgentTools(mock(McpServerRepository.class),
            mock(UserRepository.class), mock(TransactionOperations.class), historyService, generationService);
    private final ToolContext context = new ToolContext(Map.of("userId", 21L, "timezone", "Europe/Samara"));

    @Test
    void registersSearchAndGenerationTools() {
        var callbacks = MethodToolCallbackProvider.builder().toolObjects(tools).build().getToolCallbacks();
        assertTrue(java.util.Arrays.stream(callbacks).anyMatch(callback ->
                callback.getToolDefinition().name().equals("search_digest_history")));
        assertTrue(java.util.Arrays.stream(callbacks).anyMatch(callback ->
                callback.getToolDefinition().name().equals("generate_digest")));
    }

    @Test
    void takesOwnerAndTimezoneFromContextAndPassesLocalDates() {
        when(historyService.isValidQuery("релиз")).thenReturn(true);
        var from = LocalDate.of(2026, 11, 24);
        var until = from.plusDays(1);
        var result = new DigestHistoryService.Result("ok", from, until, List.of(), null);
        when(historyService.search(21L, ZoneId.of("Europe/Samara"), "релиз", from, until)).thenReturn(result);
        assertSame(result, tools.searchDigestHistory("релиз", "2026-11-24", "2026-11-25", context));
    }

    @Test
    void reportsMissingOrInvalidContext() {
        assertEquals("NO_CONTEXT", error(tools.searchDigestHistory("релиз", null, null, null)).code());
        assertEquals("NO_CONTEXT", error(tools.searchDigestHistory("релиз", null, null,
                new ToolContext(Map.of("userId", 1L, "timezone", "unknown")))).code());
        verifyNoInteractions(historyService);
    }

    @Test
    void validatesQueryAndDates() {
        assertEquals("query", error(tools.searchDigestHistory("", null, null, context)).details().getFirst().field());
        when(historyService.isValidQuery("релиз")).thenReturn(true);
        assertEquals("from", error(tools.searchDigestHistory("релиз", "2026-11-31", null, context))
                .details().getFirst().field());
        assertEquals("until", error(tools.searchDigestHistory("релиз", null, "25.11.2026", context))
                .details().getFirst().field());
        assertEquals("until", error(tools.searchDigestHistory("релиз", "2026-11-24", "2026-11-24", context))
                .details().getFirst().field());
    }

    @Test
    void returnsSafeStructuredErrors() {
        when(historyService.isValidQuery("релиз")).thenReturn(true);
        for (var code : EmbeddingOperationException.Code.values()) {
            doThrow(new EmbeddingOperationException(code, code.name(), true, false,
                    new RuntimeException("private provider details")))
                    .when(historyService).search(21L, ZoneId.of("Europe/Samara"), "релиз", null, null);
            var error = error(tools.searchDigestHistory("релиз", null, null, context));
            assertEquals(code.name(), error.code());
            assertEquals("error", error.status());
            assertTrue(error.retryable());
            assertFalse(error.message().contains("provider"));
        }
    }

    @Test
    void reportsGenerationFailureWithoutLeakingSourceDetails() {
        when(generationService.generate(21L, "сводка", null))
                .thenThrow(new DigestGenerationException("Источник недоступен", new RuntimeException("private URL")));
        assertEquals("Источник недоступен", tools.generateDigest("сводка", null, context));
    }

    private DigestAgentTools.SearchError error(Object response) {
        return assertInstanceOf(DigestAgentTools.SearchError.class, response);
    }
}
