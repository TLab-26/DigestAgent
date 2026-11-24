package com.digest.agent.service;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.domain.exception.DigestGenerationException;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.mcp.McpDigestSource;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DigestGenerationServiceTests {

    private final UserRepository users = mock(UserRepository.class);
    private final McpServerRepository servers = mock(McpServerRepository.class);
    private final McpDigestSource source = mock(McpDigestSource.class);
    private final ChatModel model = mock(ChatModel.class);
    private final DigestService digests = mock(DigestService.class);
    private final DigestGenerationService service = new DigestGenerationService(
            users, servers, source, model, mock(ToolCallingManager.class), digests);
    private final User owner = User.builder().id(1L).timezone("UTC").build();

    @Test
    void validatesRequestBeforeReadingSources() {
        assertThrows(DigestGenerationException.class, () -> service.generate(1L, " ", null));
        verifyNoInteractions(users, servers, source, model, digests);
    }

    @Test
    void rejectsSelectedSourcesThatDoNotBelongToOwner() {
        when(users.findById(1L)).thenReturn(Optional.of(owner));
        when(servers.findByUserIdAndIdIn(eq(1L), any())).thenReturn(List.of());
        assertThrows(DigestGenerationException.class, () -> service.generate(1L, "Запрос", List.of(3L)));
        verifyNoInteractions(source, model, digests);
    }

    @Test
    void doesNotGenerateOrSaveWhenAllSourcesAreUnavailable() {
        when(users.findById(1L)).thenReturn(Optional.of(owner));
        var inactive = McpServer.builder().id(3L).user(owner).status(McpStatus.UNAVAILABLE).build();
        var unavailable = McpServer.builder().id(4L).user(owner).name("Недоступный").build();
        when(servers.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(inactive, unavailable));
        when(source.connect(unavailable)).thenThrow(new IllegalStateException());
        assertThrows(DigestGenerationException.class, () -> service.generate(1L, "Запрос", List.of()));
        verify(source, never()).connect(inactive);
        verifyNoInteractions(model, digests);
    }

    @Test
    void savesPartialDigestAndClosesBothConnections() {
        var available = McpServer.builder().id(2L).user(owner).name("Новости").build();
        var unavailable = McpServer.builder().id(3L).user(owner).name("Задачи").build();
        var reader = mock(McpDigestSource.Connection.class);
        var failedReader = mock(McpDigestSource.Connection.class);
        when(users.findById(1L)).thenReturn(Optional.of(owner));
        when(servers.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(available, unavailable));
        when(source.connect(available)).thenReturn(reader);
        when(source.connect(unavailable)).thenReturn(failedReader);
        when(reader.tools()).thenReturn(List.of(mock(ToolCallback.class)));
        var defaults = OpenAiChatOptions.builder().model("configured-model").build();
        when(model.getOptions()).thenReturn(defaults);
        when(reader.wasRead()).thenReturn(true);
        when(failedReader.hasFailed()).thenReturn(true);
        when(failedReader.name()).thenReturn(unavailable.getName());
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(
                List.of(new Generation(new AssistantMessage("Факт из источника")))));
        doThrow(new IllegalStateException()).when(failedReader).close();

        service.generate(1L, "Запрос", null);
        var prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(model).call(prompt.capture());
        var options = assertInstanceOf(OpenAiChatOptions.class, prompt.getValue().getOptions());
        assertEquals("configured-model", options.getModel());
        assertEquals(reader.tools(), options.getToolCallbacks());
        assertNull(defaults.getToolCallbacks());
        verify(digests).save(owner, null, "Разовая сводка",
                "Факт из источника\n\nНедоступные источники: Задачи.");
        verify(reader).close();
        verify(failedReader).close();
    }

    @Test
    void doesNotSaveModelOutputWithoutReadingAnySource() {
        var available = McpServer.builder().id(2L).user(owner).name("Новости").build();
        var reader = mock(McpDigestSource.Connection.class);
        when(users.findById(1L)).thenReturn(Optional.of(owner));
        when(servers.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(available));
        when(source.connect(available)).thenReturn(reader);
        when(reader.tools()).thenReturn(List.of(mock(ToolCallback.class)));
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(
                List.of(new Generation(new AssistantMessage("Ответ без источника")))));

        assertThrows(DigestGenerationException.class, () -> service.generate(1L, "Запрос", null));
        verifyNoInteractions(digests);
        verify(reader).close();
    }

    @Test
    void closesSourceWhenModelFailsOrReturnsNoDigest() {
        var available = McpServer.builder().id(2L).user(owner).name("Новости").build();
        var reader = mock(McpDigestSource.Connection.class);
        when(users.findById(1L)).thenReturn(Optional.of(owner));
        when(servers.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(available));
        when(source.connect(available)).thenReturn(reader);
        when(reader.tools()).thenReturn(List.of(mock(ToolCallback.class)));
        when(model.call(any(Prompt.class))).thenThrow(new IllegalStateException()).thenReturn(null);

        assertThrows(DigestGenerationException.class, () -> service.generate(1L, "Запрос", null));
        assertThrows(DigestGenerationException.class, () -> service.generate(1L, "Запрос", null));
        verifyNoInteractions(digests);
        verify(reader, times(2)).close();
    }
}
