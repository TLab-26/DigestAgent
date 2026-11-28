package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.mcp.McpRegistrationService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.transaction.support.TransactionOperations;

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
    private final DigestAgentTools tools = new DigestAgentTools(
            mcpServerRepository,
            userRepository,
            TransactionOperations.withoutTransaction(),
            mcpRegistrationService
    );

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

        assertEquals(Set.of("register_mcp_server", "list_mcp_servers", "save_user_preference"), names);
    }

    @Test
    void registerMcpServerDelegatesToServiceAndFormatsResponse() {
        McpServer server = McpServer.builder()
                .id(15L)
                .name("YouTrack")
                .url("https://yt.local/mcp")
                .status(McpStatus.ACTIVE)
                .build();
        when(mcpRegistrationService.register(1L, "YouTrack", "https://yt.local/mcp")).thenReturn(server);

        String result = tools.registerMcpServer("YouTrack", "https://yt.local/mcp", context(1L));

        assertEquals("Источник YouTrack [id=15], статус: ACTIVE.", result);
        verify(mcpRegistrationService).register(1L, "YouTrack", "https://yt.local/mcp");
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

        assertThrows(IllegalStateException.class, () -> tools.registerMcpServer("YouTrack", "https://yt.local/mcp", null));
        assertThrows(IllegalStateException.class, () -> tools.registerMcpServer("YouTrack", "https://yt.local/mcp", emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.registerMcpServer("YouTrack", "https://yt.local/mcp", invalidTypeContext));

        assertThrows(IllegalStateException.class, () -> tools.listMcpServers(null));
        assertThrows(IllegalStateException.class, () -> tools.listMcpServers(emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.listMcpServers(invalidTypeContext));

        assertThrows(IllegalStateException.class, () -> tools.saveUserPreference("Факт", null));
        assertThrows(IllegalStateException.class, () -> tools.saveUserPreference("Факт", emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.saveUserPreference("Факт", invalidTypeContext));

        verifyNoInteractions(mcpServerRepository, userRepository, mcpRegistrationService);
    }
}
