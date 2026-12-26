package com.digest.agent.harness;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.enums.MessageRole;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Преобразует сообщения между таблицей {@code chat_messages} и форматом Spring AI {@link Message}.
 * Следит за тем, чтобы в LLM не попадали «висящие» {@code tool}-ответы без пары {@code assistant(tool_calls)}.
 */
@Component
@RequiredArgsConstructor
public class ChatHistoryMapper {

    private static final String REDACTED = "[REDACTED]";

    private final JsonMapper jsonMapper;

    public String serializeToolCalls(List<AssistantMessage.ToolCall> toolCalls) {
        if (toolCalls == null || toolCalls.isEmpty()) {
            return null;
        }
        try {
            List<AssistantMessage.ToolCall> sanitized = toolCalls.stream()
                    .map(this::sanitizeToolCall)
                    .toList();
            return jsonMapper.writeValueAsString(sanitized);
        } catch (JacksonException e) {
            throw new IllegalStateException("Не удалось сериализовать tool_calls в JSON", e);
        }
    }

    private AssistantMessage.ToolCall sanitizeToolCall(AssistantMessage.ToolCall call) {
        if (!"register_mcp_server".equals(call.name()) || !hasText(call.arguments())) {
            return call;
        }
        JsonNode root;
        try {
            root = jsonMapper.readTree(call.arguments());
        } catch (JacksonException ignored) {
            return call;
        }
        if (!(root instanceof ObjectNode obj) || !obj.has("apiKey")) {
            return call;
        }
        JsonNode keyNode = obj.get("apiKey");
        if (keyNode == null || keyNode.isNull() || (keyNode.isString() && keyNode.asString().isBlank())) {
            return call;
        }
        obj.put("apiKey", REDACTED);
        return new AssistantMessage.ToolCall(call.id(), call.type(), call.name(), jsonMapper.writeValueAsString(obj));
    }

    public List<AssistantMessage.ToolCall> deserializeToolCalls(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            AssistantMessage.ToolCall[] parsed = jsonMapper.readValue(json, AssistantMessage.ToolCall[].class);
            return parsed == null ? List.of() : Arrays.asList(parsed);
        } catch (JacksonException e) {
            throw new IllegalStateException("Не удалось десериализовать tool_calls из JSON", e);
        }
    }

    public List<Message> toPromptMessages(List<ChatMessage> chronologicalMessages) {
        if (chronologicalMessages == null || chronologicalMessages.isEmpty()) {
            return List.of();
        }

        List<Message> result = new ArrayList<>();
        int i = 0;
        while (i < chronologicalMessages.size()) {
            ChatMessage current = chronologicalMessages.get(i);
            switch (current.getRole()) {
                case user -> {
                    if (hasText(current.getContent())) {
                        result.add(new UserMessage(current.getContent()));
                    }
                    i++;
                }
                case system -> {
                    if (hasText(current.getContent())) {
                        result.add(new SystemMessage(current.getContent()));
                    }
                    i++;
                }
                case tool -> {
                    // Одиночное сообщение tool без предшествующего assistant(tool_calls) — отбрасываем.
                    i++;
                }
                case assistant -> {
                    List<AssistantMessage.ToolCall> toolCalls = deserializeToolCalls(current.getToolCalls());
                    if (toolCalls.isEmpty()) {
                        if (hasText(current.getContent())) {
                            result.add(new AssistantMessage(current.getContent()));
                        }
                        i++;
                        continue;
                    }

                    // Проверяем, что за assistant(tool_calls) сразу идут ответы на все его tool_call_id.
                    Map<String, String> namesById = new HashMap<>();
                    Set<String> expectedIds = new HashSet<>();
                    for (AssistantMessage.ToolCall tc : toolCalls) {
                        namesById.put(tc.id(), tc.name());
                        expectedIds.add(tc.id());
                    }

                    List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>();
                    Set<String> seenIds = new HashSet<>();
                    int j = i + 1;
                    while (j < chronologicalMessages.size()
                            && chronologicalMessages.get(j).getRole() == MessageRole.tool) {
                        ChatMessage toolMsg = chronologicalMessages.get(j);
                        String callId = toolMsg.getToolCallId();
                        if (callId != null && expectedIds.contains(callId)) {
                            String toolName = namesById.getOrDefault(callId, "unknown_tool");
                            String payload = toolMsg.getContent() == null ? "" : toolMsg.getContent();
                            responses.add(new ToolResponseMessage.ToolResponse(callId, toolName, payload));
                            seenIds.add(callId);
                        }
                        j++;
                    }

                    if (seenIds.containsAll(expectedIds)) {
                        result.add(AssistantMessage.builder()
                                .content(current.getContent())
                                .toolCalls(toolCalls)
                                .build());
                        result.add(ToolResponseMessage.builder().responses(responses).build());
                    }
                    i = j;
                }
            }
        }
        return result;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
