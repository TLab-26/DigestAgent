package com.digest.agent.service;

import com.digest.agent.mcp.McpSourceClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DigestGeneratorTests {

    private final ChatModel chatModel = mock(ChatModel.class);
    private final DigestGenerator generator = new DigestGenerator(chatModel, mock(McpSourceClient.class),
            JsonMapper.builder().build());

    private ChatResponse textResponse(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    @Test
    void generateDigestWithPromptTemplateReturnsModelText() {
        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("Готовый дайджест"));

        String digest = generator.generateDigest("Собери сводку");

        assertEquals("Готовый дайджест", digest);
        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        assertTrue(promptCaptor.getValue().getContents().contains("Собери сводку"));
    }

    @Test
    void generateDigestWithSourceDataBuildsSystemAndUserMessages() {
        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("Сводка по источникам"));

        String digest = generator.generateDigest("Промпт", "Событие 1");

        assertEquals("Сводка по источникам", digest);
        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        List<Message> instructions = promptCaptor.getValue().getInstructions();
        assertEquals(2, instructions.size());
        SystemMessage systemMessage = assertInstanceOf(SystemMessage.class, instructions.get(0));
        assertTrue(systemMessage.getText().contains("Составь дайджест на русском"));
        UserMessage userMessage = assertInstanceOf(UserMessage.class, instructions.get(1));
        assertTrue(userMessage.getText().contains("Промпт"));
        assertTrue(userMessage.getText().contains("Данные MCP-источников:\nСобытие 1"));
    }

    @Test
    void generateDigestThrowsWhenModelReturnsEmptyOrBlank() {
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of()));
        IllegalStateException emptyEx = assertThrows(IllegalStateException.class,
                () -> generator.generateDigest("Собери сводку"));
        assertTrue(emptyEx.getMessage().contains("empty digest"));

        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse(""));
        assertThrows(IllegalStateException.class, () -> generator.generateDigest("Собери сводку"));

        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("   "));
        assertThrows(IllegalStateException.class, () -> generator.generateDigest("Собери сводку", "Данные"));
    }
}
