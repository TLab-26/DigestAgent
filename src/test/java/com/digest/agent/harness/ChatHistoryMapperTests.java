package com.digest.agent.harness;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.enums.MessageRole;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatHistoryMapperTests {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final ChatHistoryMapper mapper = new ChatHistoryMapper(jsonMapper);

    @Test
    void serializeToolCallsReturnsNullForNullOrEmptyList() {
        assertNull(mapper.serializeToolCalls(null));
        assertNull(mapper.serializeToolCalls(List.of()));
    }

    @Test
    void serializeAndDeserializeToolCallsRoundTrip() {
        List<AssistantMessage.ToolCall> toolCalls = List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}"),
                new AssistantMessage.ToolCall("call-2", "function", "save_user_preference", "{\"fact\":\"Java\"}")
        );

        String json = mapper.serializeToolCalls(toolCalls);
        assertNotNull(json);

        List<AssistantMessage.ToolCall> restored = mapper.deserializeToolCalls(json);
        assertEquals(toolCalls, restored);
    }

    @Test
    void serializeToolCallsRedactsApiKeyForRegisterMcpServer() {
        AssistantMessage.ToolCall original = new AssistantMessage.ToolCall(
                "call-1", "function", "register_mcp_server",
                "{\"name\":\"Demo\",\"url\":\"https://example.com/mcp\",\"apiKey\":\"Bearer secret-123\"}"
        );

        String json = mapper.serializeToolCalls(List.of(original));

        assertNotNull(json);
        assertFalse(json.contains("secret-123"));
        assertTrue(original.arguments().contains("secret-123"));

        List<AssistantMessage.ToolCall> restored = mapper.deserializeToolCalls(json);
        assertEquals(1, restored.size());
        var args = jsonMapper.readTree(restored.get(0).arguments());
        assertEquals("Demo", args.path("name").asString());
        assertEquals("https://example.com/mcp", args.path("url").asString());
        assertEquals("[REDACTED]", args.path("apiKey").asString());
    }

    @Test
    void serializeToolCallsLeavesRegisterMcpServerWithoutApiKeyIntact() {
        List<AssistantMessage.ToolCall> toolCalls = List.of(
                new AssistantMessage.ToolCall("call-1", "function", "register_mcp_server",
                        "{\"name\":\"NoAuth\",\"url\":\"https://example.com/mcp\"}"),
                new AssistantMessage.ToolCall("call-2", "function", "register_mcp_server",
                        "{\"name\":\"NullAuth\",\"url\":\"https://example.com/mcp\",\"apiKey\":null}"),
                new AssistantMessage.ToolCall("call-3", "function", "register_mcp_server",
                        "{\"name\":\"BlankAuth\",\"url\":\"https://example.com/mcp\",\"apiKey\":\"   \"}")
        );

        String json = mapper.serializeToolCalls(toolCalls);
        assertNotNull(json);
        assertFalse(json.contains("[REDACTED]"));
        assertEquals(toolCalls, mapper.deserializeToolCalls(json));
    }

    @Test
    void serializeToolCallsWrapsJacksonException() {
        JsonMapper failingMapper = mock(JsonMapper.class);
        JacksonException cause = mock(JacksonException.class);
        when(failingMapper.writeValueAsString(any())).thenThrow(cause);
        ChatHistoryMapper failingChatHistoryMapper = new ChatHistoryMapper(failingMapper);

        List<AssistantMessage.ToolCall> toolCalls = List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}")
        );

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> failingChatHistoryMapper.serializeToolCalls(toolCalls)
        );
        assertTrue(ex.getMessage().contains("Не удалось сериализовать tool_calls"));
        assertSame(cause, ex.getCause());
    }

    @Test
    void deserializeToolCallsReturnsEmptyForNullBlankOrJsonNull() {
        assertEquals(List.of(), mapper.deserializeToolCalls(null));
        assertEquals(List.of(), mapper.deserializeToolCalls("   "));
        assertEquals(List.of(), mapper.deserializeToolCalls("null"));
    }

    @Test
    void deserializeToolCallsWrapsJacksonExceptionOnInvalidJson() {
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> mapper.deserializeToolCalls("{broken")
        );
        assertTrue(ex.getMessage().contains("Не удалось десериализовать tool_calls"));
        assertInstanceOf(JacksonException.class, ex.getCause());
    }

    @Test
    void toPromptMessagesReturnsEmptyForNullOrEmptyInput() {
        assertEquals(List.of(), mapper.toPromptMessages(null));
        assertEquals(List.of(), mapper.toPromptMessages(List.of()));
    }

    @Test
    void toPromptMessagesMapsUserSystemAndPlainAssistantAndSkipsBlankContent() {
        List<ChatMessage> history = List.of(
                ChatMessage.builder().role(MessageRole.system).content("Системный контекст").build(),
                ChatMessage.builder().role(MessageRole.system).content("   ").build(),
                ChatMessage.builder().role(MessageRole.user).content("Привет").build(),
                ChatMessage.builder().role(MessageRole.user).content(null).build(),
                ChatMessage.builder().role(MessageRole.assistant).content("Здравствуйте").build(),
                ChatMessage.builder().role(MessageRole.assistant).content("").build()
        );

        List<Message> messages = mapper.toPromptMessages(history);

        assertEquals(3, messages.size());
        SystemMessage systemMessage = assertInstanceOf(SystemMessage.class, messages.get(0));
        assertEquals("Системный контекст", systemMessage.getText());
        UserMessage userMessage = assertInstanceOf(UserMessage.class, messages.get(1));
        assertEquals("Привет", userMessage.getText());
        AssistantMessage assistantMessage = assertInstanceOf(AssistantMessage.class, messages.get(2));
        assertEquals("Здравствуйте", assistantMessage.getText());
        assertFalse(assistantMessage.hasToolCalls());
    }

    @Test
    void toPromptMessagesSkipsOrphanToolMessages() {
        List<ChatMessage> history = List.of(
                ChatMessage.builder().role(MessageRole.tool).toolCallId("orphan-1").content("ignored").build(),
                ChatMessage.builder().role(MessageRole.assistant).content("Обычный ответ").build(),
                ChatMessage.builder().role(MessageRole.tool).toolCallId("orphan-2").content("ignored").build(),
                ChatMessage.builder().role(MessageRole.user).content("Вопрос").build()
        );

        List<Message> messages = mapper.toPromptMessages(history);

        assertEquals(2, messages.size());
        assertInstanceOf(AssistantMessage.class, messages.get(0));
        assertInstanceOf(UserMessage.class, messages.get(1));
        assertEquals("Вопрос", messages.get(1).getText());
    }

    @Test
    void toPromptMessagesKeepsCompleteToolCallPairAndMapsNamesAndNullContent() {
        List<AssistantMessage.ToolCall> toolCalls = List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}"),
                new AssistantMessage.ToolCall("call-2", "function", "save_user_preference", "{\"fact\":\"Java\"}")
        );
        String toolCallsJson = mapper.serializeToolCalls(toolCalls);

        List<ChatMessage> history = List.of(
                ChatMessage.builder().role(MessageRole.assistant).content(null).toolCalls(toolCallsJson).build(),
                ChatMessage.builder().role(MessageRole.tool).toolCallId(null).content("missing-id").build(),
                ChatMessage.builder().role(MessageRole.tool).toolCallId("call-999").content("unrelated").build(),
                ChatMessage.builder().role(MessageRole.tool).toolCallId("call-1").content("Список серверов").build(),
                ChatMessage.builder().role(MessageRole.tool).toolCallId("call-2").content(null).build()
        );

        List<Message> messages = mapper.toPromptMessages(history);

        assertEquals(2, messages.size());
        AssistantMessage assistant = assertInstanceOf(AssistantMessage.class, messages.get(0));
        assertEquals(toolCalls, assistant.getToolCalls());

        ToolResponseMessage toolResponseMessage = assertInstanceOf(ToolResponseMessage.class, messages.get(1));
        assertEquals(2, toolResponseMessage.getResponses().size());
        assertEquals(new ToolResponseMessage.ToolResponse("call-1", "list_mcp_servers", "Список серверов"),
                toolResponseMessage.getResponses().get(0));
        assertEquals(new ToolResponseMessage.ToolResponse("call-2", "save_user_preference", ""),
                toolResponseMessage.getResponses().get(1));
    }

    @Test
    void toPromptMessagesDropsIncompleteToolCallGroupAndContinues() {
        String twoCallsJson = mapper.serializeToolCalls(List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}"),
                new AssistantMessage.ToolCall("call-2", "function", "list_active_schedules", "{}")
        ));
        String trailingCallJson = mapper.serializeToolCalls(List.of(
                new AssistantMessage.ToolCall("call-3", "function", "list_mcp_servers", "{}")
        ));

        List<ChatMessage> history = List.of(
                ChatMessage.builder().role(MessageRole.assistant).content("Проверяю").toolCalls(twoCallsJson).build(),
                ChatMessage.builder().role(MessageRole.tool).toolCallId("call-1").content("partial").build(),
                ChatMessage.builder().role(MessageRole.user).content("Дальше").build(),
                ChatMessage.builder().role(MessageRole.assistant).content("Без ответа").toolCalls(trailingCallJson).build()
        );

        List<Message> messages = mapper.toPromptMessages(history);

        assertEquals(1, messages.size());
        UserMessage userMessage = assertInstanceOf(UserMessage.class, messages.get(0));
        assertEquals("Дальше", userMessage.getText());
    }

    @Test
    void toPromptMessagesPreservesFullMultiTurnConversation() {
        String callJson = mapper.serializeToolCalls(List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}")
        ));

        List<ChatMessage> history = List.of(
                ChatMessage.builder().role(MessageRole.user).content("Какие серверы подключены?").build(),
                ChatMessage.builder().role(MessageRole.assistant).content("").toolCalls(callJson).build(),
                ChatMessage.builder().role(MessageRole.tool).toolCallId("call-1").content("YouTrack ACTIVE").build(),
                ChatMessage.builder().role(MessageRole.assistant).content("Подключён YouTrack.").build(),
                ChatMessage.builder().role(MessageRole.user).content("Спасибо").build()
        );

        List<Message> messages = mapper.toPromptMessages(history);

        assertEquals(5, messages.size());
        assertInstanceOf(UserMessage.class, messages.get(0));
        assertInstanceOf(AssistantMessage.class, messages.get(1));
        assertTrue(((AssistantMessage) messages.get(1)).hasToolCalls());
        assertInstanceOf(ToolResponseMessage.class, messages.get(2));
        assertInstanceOf(AssistantMessage.class, messages.get(3));
        assertEquals("Подключён YouTrack.", messages.get(3).getText());
        assertInstanceOf(UserMessage.class, messages.get(4));
        assertEquals("Спасибо", messages.get(4).getText());
    }
}
