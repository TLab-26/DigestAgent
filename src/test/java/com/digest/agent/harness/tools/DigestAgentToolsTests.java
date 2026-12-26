package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.embedding.DigestHistoryService;
import com.digest.agent.embedding.HistoryResponse;
import com.digest.agent.mcp.McpRegistrationService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DigestAgentToolsTests {

    private final McpServerRepository mcpServerRepository = mock(McpServerRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final McpRegistrationService mcpRegistrationService = mock(McpRegistrationService.class);
    private final DigestHistoryService historyService = mock(DigestHistoryService.class);
    private final DigestAgentTools tools = new DigestAgentTools(
            mcpServerRepository,
            userRepository,
            TransactionOperations.withoutTransaction(),
            mcpRegistrationService,
            historyService
    );

    private final ToolContext historyContext = new ToolContext(Map.of("userId", 21L, "timezone", "Europe/Samara"));

    private ToolContext context(Object userId) {
        return new ToolContext(Map.of(DigestAgentTools.CTX_USER_ID, userId));
    }

    @Test
    void springAiRegistersAllDigestAgentTools() {
        ToolCallback[] callbacks = MethodToolCallbackProvider.builder()
                .toolObjects(tools)
                .build()
                .getToolCallbacks();

        Set<String> names = Arrays.stream(callbacks)
                .map(cb -> cb.getToolDefinition().name())
                .collect(Collectors.toSet());

        assertEquals(Set.of("register_mcp_server", "list_mcp_servers", "save_user_preference", "search_digest_history"), names);
    }

    @Test
    void registerMcpServerDelegatesToServiceAndFormatsResponse() {
        McpServer server = McpServer.builder()
                .id(15L)
                .name("YouTrack")
                .url("https://yt.local/mcp")
                .status(McpStatus.ACTIVE)
                .build();
        when(mcpRegistrationService.register(1L, "YouTrack", "https://yt.local/mcp", null)).thenReturn(server);

        String result = tools.registerMcpServer("YouTrack", "https://yt.local/mcp", null, context(1L));

        assertEquals("Источник YouTrack [id=15], статус: ACTIVE.", result);
        verify(mcpRegistrationService).register(1L, "YouTrack", "https://yt.local/mcp", null);
    }

    @Test
    void registerMcpServerPassesOptionalApiKeyWithoutEchoingIt() {
        McpServer server = McpServer.builder()
                .id(16L)
                .name("Demo")
                .url("https://demo.local/mcp")
                .apiKey("secret-tok")
                .status(McpStatus.ACTIVE)
                .build();
        when(mcpRegistrationService.register(1L, "Demo", "https://demo.local/mcp", "Bearer secret-tok"))
                .thenReturn(server);

        String result = tools.registerMcpServer("Demo", "https://demo.local/mcp", "Bearer secret-tok", context(1L));

        assertEquals("Источник Demo [id=16], статус: ACTIVE.", result);
        assertFalse(result.contains("secret-tok"));
        verify(mcpRegistrationService).register(1L, "Demo", "https://demo.local/mcp", "Bearer secret-tok");
    }

    @Test
    void listMcpServersReturnsEmptyMessageWhenUserHasNoServers() {
        when(mcpServerRepository.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of());

        String result = tools.listMcpServers(context(1L));

        assertEquals("Подключённых MCP-серверов пока нет.", result);
        verify(mcpServerRepository).findByUserIdOrderByCreatedAtAsc(1L);
    }

    @Test
    void listMcpServersFormatsServersInOrderWithStatuses() {
        McpServer first = McpServer.builder()
                .id(10L)
                .name("YouTrack")
                .url("https://yt.local/mcp")
                .apiKey("secret-key")
                .status(McpStatus.ACTIVE)
                .build();
        McpServer second = McpServer.builder()
                .id(12L)
                .name("GitLab")
                .url("https://gitlab.local/mcp")
                .status(McpStatus.ERROR)
                .build();
        when(mcpServerRepository.findByUserIdOrderByCreatedAtAsc(7L)).thenReturn(List.of(first, second));

        String result = tools.listMcpServers(context(7));

        assertTrue(result.startsWith("Подключённые MCP-серверы:\n"));
        assertTrue(result.contains("- [id=10] YouTrack (https://yt.local/mcp) — статус: ACTIVE"));
        assertTrue(result.contains("- [id=12] GitLab (https://gitlab.local/mcp) — статус: ERROR"));
        assertFalse(result.contains("secret-key"));
        assertTrue(result.indexOf("id=10") < result.indexOf("id=12"));
    }

    @Test
    void saveUserPreferenceSetsInitialProfileWhenNullOrEmpty() {
        User userWithNull = User.builder().id(1L).username("u1").profileSummary(null).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(userWithNull));

        String result1 = tools.saveUserPreference("Пишет на Java", context(1L));

        assertEquals("Добавленный в память факт: Пишет на Java", result1);
        assertEquals("Пишет на Java", userWithNull.getProfileSummary());
        verify(userRepository).save(userWithNull);

        User userWithEmpty = User.builder().id(2L).username("u2").profileSummary("").build();
        when(userRepository.findById(2L)).thenReturn(Optional.of(userWithEmpty));

        String result2 = tools.saveUserPreference("Любит краткие ответы", context(2L));

        assertEquals("Добавленный в память факт: Любит краткие ответы", result2);
        assertEquals("Любит краткие ответы", userWithEmpty.getProfileSummary());
        verify(userRepository).save(userWithEmpty);
    }

    @Test
    void saveUserPreferenceAppendsFactToExistingProfile() {
        User user = User.builder()
                .id(1L)
                .username("dev")
                .profileSummary("Пишет на Java")
                .build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        String result = tools.saveUserPreference("Любит краткие ответы", context(1L));

        assertEquals("Добавленный в память факт: Любит краткие ответы", result);
        assertEquals("Пишет на Java\n- Любит краткие ответы", user.getProfileSummary());
        verify(userRepository).save(user);
    }

    @Test
    void saveUserPreferenceThrowsWhenUserNotFound() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(NoSuchElementException.class,
                () -> tools.saveUserPreference("Факт", context(99L)));

        verify(userRepository, never()).save(any());
    }

    @Test
    void missingOrInvalidUserIdInToolContextThrowsIllegalStateException() {
        ToolContext emptyContext = new ToolContext(Map.of());
        ToolContext invalidTypeContext = context("not-a-number");

        assertThrows(IllegalStateException.class, () -> tools.registerMcpServer("YouTrack", "https://yt.local/mcp", null, null));
        assertThrows(IllegalStateException.class, () -> tools.registerMcpServer("YouTrack", "https://yt.local/mcp", null, emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.registerMcpServer("YouTrack", "https://yt.local/mcp", null, invalidTypeContext));

        assertThrows(IllegalStateException.class, () -> tools.listMcpServers(null));
        assertThrows(IllegalStateException.class, () -> tools.listMcpServers(emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.listMcpServers(invalidTypeContext));

        assertThrows(IllegalStateException.class, () -> tools.saveUserPreference("Факт", null));
        assertThrows(IllegalStateException.class, () -> tools.saveUserPreference("Факт", emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.saveUserPreference("Факт", invalidTypeContext));

        verifyNoInteractions(mcpServerRepository, userRepository, mcpRegistrationService);
    }

    @Test
    void takesOwnerAndTimezoneFromContextAndPassesLocalDates() {
        when(historyService.isValidQuery("релиз")).thenReturn(true);
        var from = LocalDate.of(2026, 11, 24);
        var until = from.plusDays(1);
        var result = new HistoryResponse.Result(HistoryResponse.Status.OK, from, until, List.of(), null);
        when(historyService.search(21L, ZoneId.of("Europe/Samara"), "релиз", from, until)).thenReturn(result);
        assertSame(result, tools.searchDigestHistory("релиз", "2026-11-24", "2026-11-25", historyContext));
    }

    @Test
    void passesScheduleIdFromToolContextToHistoryService() {
        when(historyService.isValidQuery("релиз")).thenReturn(true);
        var from = LocalDate.of(2026, 11, 24);
        var until = LocalDate.of(2026, 12, 1);
        var result = new HistoryResponse.Result(HistoryResponse.Status.OK, from, until, List.of(), null);
        var scheduledContext = new ToolContext(Map.of(
                DigestAgentTools.CTX_USER_ID, 21L,
                DigestAgentTools.CTX_TIMEZONE, "Europe/Samara",
                DigestAgentTools.CTX_SCHEDULE_ID, 42L
        ));
        when(historyService.search(21L, ZoneId.of("Europe/Samara"), "релиз", from, until, 42L)).thenReturn(result);

        assertSame(result, tools.searchDigestHistory("релиз", "2026-11-24", "2026-12-01", scheduledContext));
        verify(historyService).search(21L, ZoneId.of("Europe/Samara"), "релиз", from, until, 42L);
        verify(historyService, never()).search(anyLong(), any(), anyString(), any(), any());
    }

    @Test
    void rejectsInvalidScheduleIdInToolContext() {
        var nonNumeric = new ToolContext(Map.of(
                DigestAgentTools.CTX_USER_ID, 21L,
                DigestAgentTools.CTX_TIMEZONE, "Europe/Samara",
                DigestAgentTools.CTX_SCHEDULE_ID, "abc"
        ));
        var nonPositive = new ToolContext(Map.of(
                DigestAgentTools.CTX_USER_ID, 21L,
                DigestAgentTools.CTX_TIMEZONE, "Europe/Samara",
                DigestAgentTools.CTX_SCHEDULE_ID, 0L
        ));

        assertEquals("NO_CONTEXT", error(tools.searchDigestHistory("релиз", null, null, nonNumeric)).code());
        assertEquals("NO_CONTEXT", error(tools.searchDigestHistory("релиз", null, null, nonPositive)).code());
        verifyNoInteractions(historyService);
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
        assertEquals("query", error(tools.searchDigestHistory("", null, null, historyContext)).details().getFirst().field());
        when(historyService.isValidQuery("релиз")).thenReturn(true);
        assertEquals("from", error(tools.searchDigestHistory("релиз", "2026-11-31", null, historyContext))
                .details().getFirst().field());
        assertEquals("until", error(tools.searchDigestHistory("релиз", null, "25.11.2026", historyContext))
                .details().getFirst().field());
        assertEquals("until", error(tools.searchDigestHistory("релиз", "2026-11-24", "2026-11-24", historyContext))
                .details().getFirst().field());
    }

    @Test
    void returnsSafeStructuredErrors() {
        when(historyService.isValidQuery("релиз")).thenReturn(true);
        for (var code : EmbeddingOperationException.Code.values()) {
            doThrow(new EmbeddingOperationException(code, code.name(), true, false,
                    new RuntimeException("private provider details")))
                    .when(historyService).search(21L, ZoneId.of("Europe/Samara"), "релиз", null, null);
            var error = error(tools.searchDigestHistory("релиз", null, null, historyContext));
            assertEquals(code.name(), error.code());
            assertEquals(HistoryResponse.Status.ERROR, error.status());
            assertTrue(error.retryable());
            assertFalse(error.message().contains("provider"));
        }
    }

    private HistoryResponse.SearchError error(Object response) {
        return assertInstanceOf(HistoryResponse.SearchError.class, response);
    }
}
