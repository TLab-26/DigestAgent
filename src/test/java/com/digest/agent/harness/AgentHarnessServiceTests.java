package com.digest.agent.harness;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.embedding.DigestHistoryService;
import com.digest.agent.embedding.HistoryResponse;
import com.digest.agent.harness.tools.DigestAgentTools;
import com.digest.agent.harness.tools.OneTimeDigestTools;
import com.digest.agent.harness.tools.SchedulerTools;
import com.digest.agent.mcp.McpRegistrationService;
import com.digest.agent.mcp.McpSourceClient;
import com.digest.agent.scheduler.ScheduleService;
import com.digest.agent.service.DigestGenerator;
import com.digest.agent.service.DigestService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolExecutionResult;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AgentHarnessServiceTests {

    private final ChatModel chatModel = mock(ChatModel.class);
    private final ToolCallingManager toolCallingManager = mock(ToolCallingManager.class);
    private final ChatSessionRepository sessionRepository = mock(ChatSessionRepository.class);
    private final ChatMessageRepository messageRepository = mock(ChatMessageRepository.class);
    private final McpServerRepository mcpServerRepository = mock(McpServerRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final McpRegistrationService mcpRegistrationService = mock(McpRegistrationService.class);
    private final McpSourceClient mcpSourceClient = mock(McpSourceClient.class);
    private final DigestService digestService = mock(DigestService.class);
    private final ScheduleService scheduleService = mock(ScheduleService.class);
    private final ChatHistoryMapper historyMapper = new ChatHistoryMapper(JsonMapper.builder().build());

    private AgentHarnessService createService(ToolCallingManager manager, int maxSteps) {
        DigestAgentTools digestTools = new DigestAgentTools(
                mcpServerRepository,
                userRepository,
                TransactionOperations.withoutTransaction(),
                mcpRegistrationService,
                mock(DigestHistoryService.class)
        );
        SchedulerTools schedulerTools = new SchedulerTools(scheduleService);
        return new AgentHarnessService(
                chatModel,
                manager,
                sessionRepository,
                messageRepository,
                digestTools,
                new OneTimeDigestTools(mcpServerRepository, userRepository,
                        new DigestGenerator(chatModel, mcpSourceClient, JsonMapper.builder().build()), digestService),
                schedulerTools,
                historyMapper,
                TransactionOperations.withoutTransaction(),
                maxSteps
        );
    }

    private ChatSession session(Long id, User user, String summary) {
        return ChatSession.builder()
                .id(id)
                .user(user)
                .summary(summary)
                .updatedAt(Instant.parse("2026-11-20T00:00:00Z"))
                .build();
    }

    private ChatResponse textResponse(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private ChatResponse toolCallResponse(String text, List<AssistantMessage.ToolCall> toolCalls) {
        AssistantMessage assistantMessage = AssistantMessage.builder()
                .content(text)
                .toolCalls(toolCalls)
                .build();
        return new ChatResponse(List.of(new Generation(assistantMessage)));
    }

    @Test
    void runChatTurnThrowsWhenSessionNotFound() {
        AgentHarnessService service = createService(toolCallingManager, 5);
        when(sessionRepository.findById(404L)).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.runChatTurn(404L)
        );
        assertTrue(ex.getMessage().contains("404"));
        verifyNoInteractions(chatModel, toolCallingManager);
    }

    @Test
    void runChatTurnReturnsDirectAnswerAndBuildsPromptWithReversedHistoryAndContext() {
        AgentHarnessService service = createService(toolCallingManager, 5);
        User user = User.builder()
                .id(1L)
                .username("dev")
                .timezone("Europe/Samara")
                .profileSummary("Пишет на Java")
                .build();
        ChatSession chatSession = session(10L, user, "Обсуждали дайджест");

        ChatMessage newerUser = ChatMessage.builder().role(MessageRole.user).content("Новый вопрос").build();
        ChatMessage olderAssistant = ChatMessage.builder().role(MessageRole.assistant).content("Прошлый ответ").build();
        ChatMessage oldestUser = ChatMessage.builder().role(MessageRole.user).content("Первый вопрос").build();

        when(sessionRepository.findById(10L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(10L))
                .thenReturn(List.of(newerUser, olderAssistant, oldestUser));
        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("Готово"));
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        ChatMessage saved = service.runChatTurn(10L);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        verifyNoInteractions(toolCallingManager);

        Prompt prompt = promptCaptor.getValue();
        List<Message> instructions = prompt.getInstructions();
        assertEquals(4, instructions.size());
        SystemMessage systemMessage = assertInstanceOf(SystemMessage.class, instructions.get(0));
        assertTrue(systemMessage.getText().contains("Europe/Samara"));
        assertTrue(systemMessage.getText().contains("Пишет на Java"));
        assertTrue(systemMessage.getText().contains("Обсуждали дайджест"));
        assertTrue(systemMessage.getText().contains("create_one_time_digest"));
        assertTrue(systemMessage.getText().contains("create_schedule"));
        assertTrue(systemMessage.getText().contains("search_digest_history"));

        assertEquals("Первый вопрос", instructions.get(1).getText());
        assertEquals("Прошлый ответ", instructions.get(2).getText());
        assertEquals("Новый вопрос", instructions.get(3).getText());

        ToolCallingChatOptions options = assertInstanceOf(ToolCallingChatOptions.class, prompt.getOptions());
        Set<String> toolNames = options.getToolCallbacks().stream()
                .map(cb -> cb.getToolDefinition().name())
                .collect(Collectors.toSet());
        assertEquals(Set.of(
                "register_mcp_server",
                "list_mcp_servers",
                "save_user_preference",
                "search_digest_history",
                "create_one_time_digest",
                "create_schedule",
                "list_active_schedules",
                "list_schedules",
                "get_schedule",
                "delete_schedule",
                "update_schedule"
        ), toolNames);
        assertEquals(1L, options.getToolContext().get(DigestAgentTools.CTX_USER_ID));
        assertEquals("Europe/Samara", options.getToolContext().get(DigestAgentTools.CTX_TIMEZONE));

        assertEquals(MessageRole.assistant, saved.getRole());
        assertEquals("Готово", saved.getContent());
        assertNull(saved.getToolCalls());
        verify(sessionRepository).save(chatSession);
        assertTrue(chatSession.getUpdatedAt().isAfter(Instant.parse("2026-11-20T00:00:00Z")));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"   ", "unknown"})
    void runChatTurnOmitsOptionalPromptSectionsAndDefaultsInvalidTimezoneToMoscow(String timezone) {
        AgentHarnessService service = createService(toolCallingManager, 5);
        User user = User.builder()
                .id(1L)
                .username("dev")
                .timezone(timezone)
                .profileSummary(null)
                .build();
        ChatSession chatSession = session(11L, user, "");

        when(sessionRepository.findById(11L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(11L)).thenReturn(List.of());
        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("Ок"));
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        service.runChatTurn(11L);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());

        SystemMessage systemMessage = assertInstanceOf(SystemMessage.class, promptCaptor.getValue().getInstructions().get(0));
        assertTrue(systemMessage.getText().contains("Europe/Moscow"));
        var options = (ToolCallingChatOptions) promptCaptor.getValue().getOptions();
        assertEquals("Europe/Moscow", options.getToolContext().get(DigestAgentTools.CTX_TIMEZONE));
        assertFalse(systemMessage.getText().contains("Используй эти факты о пользователе"));
        assertFalse(systemMessage.getText().contains("Этот диалог начался раньше"));
    }

    @Test
    void runChatTurnMutatesDefaultToolCallingChatOptionsWhenPresent() {
        AgentHarnessService service = createService(toolCallingManager, 5);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(12L, user, null);

        ToolCallingChatOptions defaultOptions = ToolCallingChatOptions.builder()
                .model("test-model")
                .temperature(0.3)
                .build();
        when(chatModel.getOptions()).thenReturn(defaultOptions);
        when(sessionRepository.findById(12L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(12L)).thenReturn(List.of());
        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("Ок"));
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        service.runChatTurn(12L);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());

        ToolCallingChatOptions options = assertInstanceOf(ToolCallingChatOptions.class, promptCaptor.getValue().getOptions());
        assertEquals("test-model", options.getModel());
        assertEquals(0.3, options.getTemperature());
        assertEquals(11, options.getToolCallbacks().size());
        assertEquals(1L, options.getToolContext().get(DigestAgentTools.CTX_USER_ID));
    }

    @Test
    void runChatTurnSavesPlaceholderWhenModelReturnsEmptyOrBlankResponse() {
        AgentHarnessService service = createService(toolCallingManager, 5);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(13L, user, null);

        when(sessionRepository.findById(13L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(13L)).thenReturn(List.of());
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of()));
        assertEquals("(пустой ответ модели)", service.runChatTurn(13L).getContent());

        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse(""));
        assertEquals("(пустой ответ модели)", service.runChatTurn(13L).getContent());

        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("   "));
        assertEquals("(пустой ответ модели)", service.runChatTurn(13L).getContent());
    }

    @Test
    void runChatTurnExecutesMultiStepToolLoopAndPersistsAllMessages() {
        AgentHarnessService service = createService(toolCallingManager, 5);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(14L, user, null);
        ChatMessage userMsg = ChatMessage.builder().role(MessageRole.user).content("Проверь серверы").build();

        List<AssistantMessage.ToolCall> toolCalls = List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}"),
                new AssistantMessage.ToolCall("call-2", "function", "list_active_schedules", "{}")
        );
        ChatResponse step1Response = toolCallResponse("Проверяю серверы", toolCalls);
        ToolResponseMessage toolResponseMessage = ToolResponseMessage.builder()
                .responses(List.of(
                        new ToolResponseMessage.ToolResponse("call-1", "list_mcp_servers", "res-1"),
                        new ToolResponseMessage.ToolResponse("call-2", "list_active_schedules", "res-2")
                ))
                .build();
        ChatResponse step2Response = textResponse("Вот результат");

        when(sessionRepository.findById(14L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(14L)).thenReturn(List.of(userMsg));
        when(chatModel.call(any(Prompt.class))).thenReturn(step1Response, step2Response);
        when(toolCallingManager.executeToolCalls(any(Prompt.class), eq(step1Response)))
                .thenReturn(DefaultToolExecutionResult.builder()
                        .conversationHistory(List.of(toolResponseMessage))
                        .returnDirect(false)
                        .build());
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        ChatMessage finalMessage = service.runChatTurn(14L);

        assertEquals("Вот результат", finalMessage.getContent());

        ArgumentCaptor<ChatMessage> savedCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageRepository, times(4)).save(savedCaptor.capture());
        List<ChatMessage> saved = savedCaptor.getAllValues();

        assertEquals(MessageRole.assistant, saved.get(0).getRole());
        assertEquals("Проверяю серверы", saved.get(0).getContent());
        assertEquals(toolCalls, historyMapper.deserializeToolCalls(saved.get(0).getToolCalls()));

        assertEquals(MessageRole.tool, saved.get(1).getRole());
        assertEquals("call-1", saved.get(1).getToolCallId());
        assertEquals("res-1", saved.get(1).getContent());

        assertEquals(MessageRole.tool, saved.get(2).getRole());
        assertEquals("call-2", saved.get(2).getToolCallId());
        assertEquals("res-2", saved.get(2).getContent());

        assertEquals(MessageRole.assistant, saved.get(3).getRole());
        assertEquals("Вот результат", saved.get(3).getContent());
        assertNull(saved.get(3).getToolCalls());

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(2)).call(promptCaptor.capture());
        List<Message> secondPromptMessages = promptCaptor.getAllValues().get(1).getInstructions();
        assertEquals(4, secondPromptMessages.size());
        assertInstanceOf(AssistantMessage.class, secondPromptMessages.get(2));
        assertSame(toolResponseMessage, secondPromptMessages.get(3));
    }

    @Test
    void runChatTurnReturnsDirectToolOutputWithoutSecondLlmCall() {
        AgentHarnessService service = createService(toolCallingManager, 5);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(15L, user, null);

        ChatResponse callResponse = toolCallResponse("", List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}")
        ));
        ToolResponseMessage nonEmptyToolResponse = ToolResponseMessage.builder()
                .responses(List.of(new ToolResponseMessage.ToolResponse("call-1", "list_mcp_servers", "Прямой результат")))
                .build();
        ToolResponseMessage emptyToolResponse = ToolResponseMessage.builder()
                .responses(List.of())
                .build();

        when(sessionRepository.findById(15L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(15L)).thenReturn(List.of());
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(chatModel.call(any(Prompt.class))).thenReturn(callResponse);
        when(toolCallingManager.executeToolCalls(any(Prompt.class), eq(callResponse)))
                .thenReturn(DefaultToolExecutionResult.builder()
                        .conversationHistory(List.of(nonEmptyToolResponse))
                        .returnDirect(true)
                        .build())
                .thenReturn(DefaultToolExecutionResult.builder()
                        .conversationHistory(List.of(emptyToolResponse))
                        .returnDirect(true)
                        .build());

        ChatMessage directMsg = service.runChatTurn(15L);
        assertEquals("Прямой результат", directMsg.getContent());

        ChatMessage emptyDirectMsg = service.runChatTurn(15L);
        assertEquals("(выполнено)", emptyDirectMsg.getContent());

        verify(chatModel, times(2)).call(any(Prompt.class));
    }

    @Test
    void runChatTurnThrowsWhenToolCallingManagerOmitsToolResponseMessage() {
        AgentHarnessService service = createService(toolCallingManager, 5);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(16L, user, null);

        ChatResponse callResponse = toolCallResponse("", List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}")
        ));

        when(sessionRepository.findById(16L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(16L)).thenReturn(List.of());
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(chatModel.call(any(Prompt.class))).thenReturn(callResponse);
        when(toolCallingManager.executeToolCalls(any(Prompt.class), eq(callResponse)))
                .thenReturn(DefaultToolExecutionResult.builder()
                        .conversationHistory(List.of(new UserMessage("unexpected")))
                        .returnDirect(false)
                        .build());

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.runChatTurn(16L)
        );
        assertTrue(ex.getMessage().contains("ToolResponseMessage"));
    }

    @Test
    void runChatTurnStopsAtMaxStepsAndReturnsFallbackMessage() {
        AgentHarnessService service = createService(toolCallingManager, 2);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(17L, user, null);

        ChatResponse callResponse = toolCallResponse("", List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}")
        ));
        ToolResponseMessage toolResponse = ToolResponseMessage.builder()
                .responses(List.of(new ToolResponseMessage.ToolResponse("call-1", "list_mcp_servers", "ok")))
                .build();

        when(sessionRepository.findById(17L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(17L)).thenReturn(List.of());
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(chatModel.call(any(Prompt.class))).thenReturn(callResponse);
        when(toolCallingManager.executeToolCalls(any(Prompt.class), eq(callResponse)))
                .thenReturn(DefaultToolExecutionResult.builder()
                        .conversationHistory(List.of(toolResponse))
                        .returnDirect(false)
                        .build());

        ChatMessage fallback = service.runChatTurn(17L);

        assertEquals("Достигнут лимит шагов агента (2). Пожалуйста, уточните запрос.", fallback.getContent());
        verify(chatModel, times(2)).call(any(Prompt.class));
        verify(toolCallingManager, times(2)).executeToolCalls(any(Prompt.class), eq(callResponse));
    }

    @Test
    void constructorClampsNonPositiveMaxStepsToOne() {
        AgentHarnessService service = createService(toolCallingManager, 0);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(18L, user, null);

        ChatResponse callResponse = toolCallResponse("", List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}")
        ));
        ToolResponseMessage toolResponse = ToolResponseMessage.builder()
                .responses(List.of(new ToolResponseMessage.ToolResponse("call-1", "list_mcp_servers", "ok")))
                .build();

        when(sessionRepository.findById(18L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(18L)).thenReturn(List.of());
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(chatModel.call(any(Prompt.class))).thenReturn(callResponse);
        when(toolCallingManager.executeToolCalls(any(Prompt.class), eq(callResponse)))
                .thenReturn(DefaultToolExecutionResult.builder()
                        .conversationHistory(List.of(toolResponse))
                        .returnDirect(false)
                        .build());

        ChatMessage fallback = service.runChatTurn(18L);

        assertEquals("Достигнут лимит шагов агента (1). Пожалуйста, уточните запрос.", fallback.getContent());
        verify(chatModel, times(1)).call(any(Prompt.class));
    }

    @Test
    void runChatTurnExecutesRealToolThroughDefaultToolCallingManager() {
        ToolCallingManager realToolCallingManager = ToolCallingManager.builder().build();
        AgentHarnessService service = createService(realToolCallingManager, 3);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(19L, user, null);
        McpServer server = McpServer.builder()
                .id(5L)
                .user(user)
                .name("YouTrack")
                .url("https://yt.local/mcp")
                .status(McpStatus.ACTIVE)
                .build();

        when(sessionRepository.findById(19L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(19L)).thenReturn(List.of());
        when(mcpServerRepository.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(server));
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        ChatResponse callResponse = toolCallResponse("", List.of(
                new AssistantMessage.ToolCall("call-1", "function", "list_mcp_servers", "{}")
        ));
        when(chatModel.call(any(Prompt.class))).thenReturn(callResponse, textResponse("Готово"));

        ChatMessage result = service.runChatTurn(19L);

        assertEquals("Готово", result.getContent());
        verify(mcpServerRepository).findByUserIdOrderByCreatedAtAsc(1L);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(2)).call(promptCaptor.capture());
        List<Message> secondPromptMessages = promptCaptor.getAllValues().get(1).getInstructions();
        ToolResponseMessage toolResponseMessage = assertInstanceOf(
                ToolResponseMessage.class,
                secondPromptMessages.get(secondPromptMessages.size() - 1)
        );
        String toolOutput = toolResponseMessage.getResponses().get(0).responseData();
        assertTrue(toolOutput.contains("YouTrack"));
        assertTrue(toolOutput.contains("ACTIVE"));
    }

    @Test
    void retriesConflictingToolCallsWithoutExecutingOrPersistingEitherAction() {
        var service = createService(toolCallingManager, 2);
        var user = User.builder().id(1L).build();
        when(sessionRepository.findById(21L)).thenReturn(Optional.of(session(21L, user, null)));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(21L)).thenReturn(List.of());
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(chatModel.call(any(Prompt.class))).thenReturn(
                toolCallResponse("", List.of(
                        new AssistantMessage.ToolCall("one", "function", "create_one_time_digest", "{}"),
                        new AssistantMessage.ToolCall("daily", "function", "create_schedule", "{}"))),
                textResponse("Какие источники включить в сводку?"));

        var reply = service.runChatTurn(21L);

        assertEquals("Какие источники включить в сводку?", reply.getContent());
        verifyNoInteractions(toolCallingManager, scheduleService, digestService, mcpSourceClient);
        verify(messageRepository).save(reply);
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(2)).call(prompts.capture());
        assertTrue(prompts.getValue().getContents().contains("Предыдущая группа вызовов не выполнена"));
    }

    @Test
    void createsOneTimeDigestWithSelectedSourceAndReturnsExactTextAndLink() {
        var service = createService(ToolCallingManager.builder().build(), 3);
        var user = User.builder().id(1L).build();
        var mail = McpServer.builder().id(5L).user(user).name("Почта").url("https://mail.local/mcp").build();
        var news = McpServer.builder().id(6L).user(user).name("Новости").url("https://news.local/mcp").build();
        var request = ChatMessage.builder().role(MessageRole.user)
                .content("Что нового в моей почте? Сделай краткую сводку").build();
        when(sessionRepository.findById(20L)).thenReturn(Optional.of(session(20L, user, null)));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(20L)).thenReturn(List.of(request));
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(mcpServerRepository.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(mail, news));
        when(mcpServerRepository.findByUserIdAndIdIn(1L, Set.of(5L))).thenReturn(List.of(mail));
        when(mcpSourceClient.callTool(eq(URI.create(mail.getUrl())), eq("list_updates"), anyMap()))
                .thenReturn(CallToolResult.builder().addTextContent("[{\"subject\":\"Встреча\"}]").build());

        String text = "Почта\n\n- Назначена встреча.";
        when(chatModel.call(any(Prompt.class))).thenReturn(
                toolCallResponse("", List.of(new AssistantMessage.ToolCall("list", "function", "list_mcp_servers", "{}"))),
                toolCallResponse("", List.of(new AssistantMessage.ToolCall("create", "function", "create_one_time_digest",
                        """
                        {"title":"Моя почта","prompt":"Кратко о письмах","mcpServerIds":[5,5]}
                        """))),
                textResponse(text));
        when(digestService.save(user, null, "Моя почта", text))
                .thenReturn(Digest.builder().id(42L).content(text).build());

        var response = service.runChatTurn(20L);

        assertEquals(text + "\n\n[Открыть сводку](/digests/42)", response.getContent());
        verify(digestService).save(user, null, "Моя почта", text);
        verifyNoInteractions(scheduleService);
        ArgumentCaptor<Map<String, Object>> args = ArgumentCaptor.captor();
        verify(mcpSourceClient).callTool(eq(URI.create(mail.getUrl())), eq("list_updates"), args.capture());
        verifyNoMoreInteractions(mcpSourceClient);
        Instant from = Instant.parse((String) args.getValue().get("from"));
        Instant to = Instant.parse((String) args.getValue().get("to"));
        assertEquals(Duration.ofHours(24), Duration.between(from, to));
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(3)).call(prompts.capture());
        String generation = prompts.getValue().getContents();
        assertTrue(generation.contains("Кратко о письмах"));
        assertTrue(generation.contains("Встреча"));
        assertFalse(generation.contains("Новости"));
    }

    @Test
    void generateDigestWithRequestExposesOnlySearchHistoryAndExtraToolsAndMentionsPeriod() {
        DigestHistoryService historyService = mock(DigestHistoryService.class);
        AgentHarnessService service = createServiceWithHistory(ToolCallingManager.builder().build(), 3, historyService);
        ToolCallback[] mcpCallbacks = MethodToolCallbackProvider.builder()
                .toolObjects(new StubListUpdatesTool())
                .build()
                .getToolCallbacks();
        DigestGenerationRequest request = new DigestGenerationRequest(
                7L,
                ZoneId.of("Europe/Samara"),
                42L,
                "Недельная сводка",
                "Собери изменения по задачам",
                Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-12-08T00:00:00Z"),
                168,
                "[{\"source\":\"Jira\",\"content\":\"DEMO-1\"}]",
                List.of("Jira"),
                List.of(mcpCallbacks)
        );
        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("Итог"));

        String digest = service.generateDigest(request);

        assertEquals("Итог", digest);
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        Prompt prompt = captor.getValue();
        ToolCallingChatOptions options = assertInstanceOf(ToolCallingChatOptions.class, prompt.getOptions());
        Set<String> toolNames = options.getToolCallbacks().stream()
                .map(cb -> cb.getToolDefinition().name())
                .collect(Collectors.toSet());
        assertEquals(Set.of("search_digest_history", "list_updates"), toolNames);
        String historyToolDescription = options.getToolCallbacks().stream()
                .filter(cb -> "search_digest_history".equals(cb.getToolDefinition().name()))
                .findFirst()
                .orElseThrow()
                .getToolDefinition()
                .description();
        assertTrue(historyToolDescription.contains("развёрнутый содержательный запрос"));
        assertTrue(historyToolDescription.contains("а не только код задачи"));
        assertEquals(7L, options.getToolContext().get(DigestAgentTools.CTX_USER_ID));
        assertEquals("Europe/Samara", options.getToolContext().get(DigestAgentTools.CTX_TIMEZONE));
        assertEquals(42L, options.getToolContext().get(DigestAgentTools.CTX_SCHEDULE_ID));
        String systemText = prompt.getInstructions().getFirst().getText();
        DateTimeFormatter timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z");
        ZoneId samara = ZoneId.of("Europe/Samara");
        assertTrue(systemText.contains(timeFmt.format(request.periodFrom().atZone(samara))));
        assertTrue(systemText.contains(timeFmt.format(request.periodTo().atZone(samara))));
        assertTrue(systemText.contains("2026-12-01 04:00"));
        assertTrue(systemText.contains("2026-12-08 04:00"));
        assertFalse(systemText.contains("2026-12-01T00:00:00Z"));
        assertFalse(systemText.contains("2026-12-08T00:00:00Z"));
        assertTrue(systemText.contains("168"));
        assertTrue(systemText.contains("list_updates"));
        assertTrue(systemText.contains("search_digest_history"));
        assertTrue(systemText.contains("Перед составлением сводки обязательно вызови search_digest_history"));
        assertTrue(systemText.contains("Не включай в выпуск записи, события и ссылки (URL)"));
        assertTrue(systemText.contains("Jira"));
    }

    @Test
    void generateDigestWithRequestRunsBothListUpdatesAndSearchDigestHistoryTools() {
        DigestHistoryService historyService = mock(DigestHistoryService.class);
        when(historyService.isValidQuery("DEMO-1")).thenReturn(true);
        when(historyService.search(7L, ZoneId.of("Europe/Samara"), "DEMO-1", null, null, 42L))
                .thenReturn(new HistoryResponse.Result(
                        HistoryResponse.Status.OK,
                        LocalDate.of(2026, 12, 1),
                        LocalDate.of(2026, 12, 8),
                        List.of(new HistoryResponse.Match(
                                100L, "Прошлый выпуск", Instant.parse("2026-12-07T05:00:00Z"),
                                0, "Ранее DEMO-1 была Open", 0.9, 42L, "Недельная сводка")),
                        null
                ));

        AgentHarnessService service = createServiceWithHistory(ToolCallingManager.builder().build(), 4, historyService);
        ToolCallback[] mcpCallbacks = MethodToolCallbackProvider.builder()
                .toolObjects(new StubListUpdatesTool())
                .build()
                .getToolCallbacks();
        DigestGenerationRequest request = new DigestGenerationRequest(
                7L,
                ZoneId.of("Europe/Samara"),
                42L,
                "Недельная сводка",
                "Выдели изменения по DEMO-1",
                Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-12-08T00:00:00Z"),
                168,
                "[]",
                List.of("Jira"),
                List.of(mcpCallbacks)
        );

        ChatResponse toolCallStep = toolCallResponse("", List.of(
                new AssistantMessage.ToolCall("call-mcp", "function", "list_updates",
                        "{\"from\":\"2026-12-01T00:00:00Z\",\"to\":\"2026-12-08T00:00:00Z\"}"),
                new AssistantMessage.ToolCall("call-rag", "function", "search_digest_history",
                        "{\"query\":\"DEMO-1\"}")
        ));
        when(chatModel.call(any(Prompt.class))).thenReturn(toolCallStep, textResponse("DEMO-1: Open -> Done"));

        String digest = service.generateDigest(request);

        assertEquals("DEMO-1: Open -> Done", digest);
        verify(historyService).search(7L, ZoneId.of("Europe/Samara"), "DEMO-1", null, null, 42L);
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(2)).call(captor.capture());
        List<Message> secondMessages = captor.getAllValues().get(1).getInstructions();
        ToolResponseMessage toolResponses = assertInstanceOf(ToolResponseMessage.class, secondMessages.getLast());
        assertEquals(2, toolResponses.getResponses().size());
        assertTrue(toolResponses.getResponses().stream().anyMatch(r -> r.responseData().contains("DEMO-1 is Done")));
        assertTrue(toolResponses.getResponses().stream().anyMatch(r -> r.responseData().contains("Ранее DEMO-1 была Open")));
    }

    @Test
    void generateDigestWithRequestThrowsWhenMaxStepsExhaustedOrBlank() {
        DigestHistoryService historyService = mock(DigestHistoryService.class);
        when(historyService.isValidQuery(anyString())).thenReturn(true);
        when(historyService.search(anyLong(), any(), anyString(), any(), any(), anyLong()))
                .thenReturn(new HistoryResponse.Result(HistoryResponse.Status.OK, null, null, List.of(), null));

        AgentHarnessService service = createServiceWithHistory(ToolCallingManager.builder().build(), 1, historyService);
        DigestGenerationRequest request = new DigestGenerationRequest(
                7L, ZoneId.of("Europe/Moscow"), 42L, "Test", "Prompt",
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-02T00:00:00Z"),
                24, "[]", List.of(), List.of()
        );

        when(chatModel.call(any(Prompt.class))).thenReturn(toolCallResponse("", List.of(
                new AssistantMessage.ToolCall("call-1", "function", "search_digest_history", "{\"query\":\"q\"}")
        )));
        assertThrows(IllegalStateException.class, () -> service.generateDigest(request));

        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("   "));
        assertThrows(IllegalStateException.class, () -> service.generateDigest(request));
    }

    @Test
    void chatSystemPromptMentionsPeriodHoursIndependenceFromCron() {
        AgentHarnessService service = createService(toolCallingManager, 5);
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        ChatSession chatSession = session(20L, user, null);
        when(sessionRepository.findById(20L)).thenReturn(Optional.of(chatSession));
        when(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(20L)).thenReturn(List.of());
        when(chatModel.call(any(Prompt.class))).thenReturn(textResponse("Ок"));
        when(messageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        service.runChatTurn(20L);

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        String systemText = captor.getValue().getInstructions().getFirst().getText();
        assertTrue(systemText.contains("periodHours"));
    }

    private AgentHarnessService createServiceWithHistory(ToolCallingManager manager, int maxSteps, DigestHistoryService historyService) {
        DigestAgentTools digestTools = new DigestAgentTools(
                mcpServerRepository,
                userRepository,
                TransactionOperations.withoutTransaction(),
                mcpRegistrationService,
                historyService
        );
        SchedulerTools schedulerTools = new SchedulerTools(scheduleService);
        return new AgentHarnessService(
                chatModel,
                manager,
                sessionRepository,
                messageRepository,
                digestTools,
                new OneTimeDigestTools(mcpServerRepository, userRepository,
                        new DigestGenerator(chatModel, mcpSourceClient, JsonMapper.builder().build()), digestService),
                schedulerTools,
                historyMapper,
                TransactionOperations.withoutTransaction(),
                maxSteps
        );
    }

    public static final class StubListUpdatesTool {
        @Tool(name = "list_updates", description = "Stub MCP list_updates")
        public String listUpdates(String from, String to) {
            return "{\"updates\":[\"DEMO-1 is Done\"]}";
        }
    }
}
