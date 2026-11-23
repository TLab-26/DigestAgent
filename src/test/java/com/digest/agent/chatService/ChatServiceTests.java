package com.digest.agent.chatService;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.service.ChatService;
import com.digest.agent.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionOperations;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatServiceTests {

    @Mock
    private ChatSessionRepository sessionRepository;
    @Mock
    private ChatMessageRepository messageRepository;
    @Mock
    private UserService userService;
    @Mock
    private AgentHarnessService agentHarnessService;
    @Mock
    private TransactionOperations transactionOperations;
    @Mock
    private ChatModel chatModel;
    @Mock
    private Executor summaryExecutor;

    private ChatService chatService;
    private final Long sessionId = 1L;
    private ChatSession session;

    @BeforeEach
    void setUp() {
        lenient().doAnswer(invocation -> {
            Consumer<TransactionStatus> consumer = invocation.getArgument(0);
            consumer.accept(null);
            return null;
        }).when(transactionOperations).executeWithoutResult(any());

        session = ChatSession.builder()
                .id(sessionId)
                .summaryUntilMessageId(null)
                .summary(null)
                .build();

        chatService = new ChatService(
                sessionRepository,
                messageRepository,
                userService,
                agentHarnessService,
                transactionOperations,
                chatModel,
                summaryExecutor
        );
    }

    private ChatMessage message(Long id, MessageRole role, String content) {
        return ChatMessage.builder()
                .id(id)
                .role(role)
                .content(content)
                .build();
    }

    // ---------- sendMessage ----------

    @Test
    void sendMessage_savesUserMessageAndCallsHarness() {
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));
        ChatMessage response = message(2L, MessageRole.assistant, "response");
        when(agentHarnessService.runChatTurn(sessionId)).thenReturn(response);
        when(messageRepository.countUnsummarized(sessionId)).thenReturn(0L);

        ChatMessage result = chatService.sendMessage(sessionId, "hello");

        assertEquals(response, result);
        verify(messageRepository).save(argThat(msg ->
                msg.getRole() == MessageRole.user && "hello".equals(msg.getContent())));
        verify(agentHarnessService).runChatTurn(sessionId);
        verify(summaryExecutor, never()).execute(any());
    }

    @Test
    void sendMessage_blankContent_throwsIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class,
                () -> chatService.sendMessage(sessionId, "   "));
    }

    @Test
    void sendMessage_harnessThrows_wrapsInRuntimeException() {
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));
        when(agentHarnessService.runChatTurn(sessionId))
                .thenThrow(new RuntimeException("LLM error"));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> chatService.sendMessage(sessionId, "hello"));
        assertTrue(ex.getMessage().contains("LLM error"));
    }

    // ---------- триггер сжатия (через sendMessage) ----------

    @Test
    void sendMessage_unsummarizedBelowTrigger_doesNotSubmit() {
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));
        when(agentHarnessService.runChatTurn(sessionId))
                .thenReturn(message(2L, MessageRole.assistant, "ok"));
        when(messageRepository.countUnsummarized(sessionId)).thenReturn(20L); // равно порогу

        chatService.sendMessage(sessionId, "hello");

        verify(summaryExecutor, never()).execute(any());
    }

    @Test
    void sendMessage_unsummarizedAboveTrigger_submitsAndRunsSummarizeHistory() {
        ChatService spyService = spy(chatService);
        doNothing().when(spyService).summarizeHistory(sessionId);

        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));
        when(agentHarnessService.runChatTurn(sessionId))
                .thenReturn(message(2L, MessageRole.assistant, "ok"));
        when(messageRepository.countUnsummarized(sessionId)).thenReturn(21L);

        spyService.sendMessage(sessionId, "hello");

        ArgumentCaptor<Runnable> taskCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(summaryExecutor).execute(taskCaptor.capture());

        // выполняем задачу и проверяем, что summarizeHistory вызван
        taskCaptor.getValue().run();
        verify(spyService).summarizeHistory(sessionId);

        when(messageRepository.countUnsummarized(sessionId)).thenReturn(21L);
        spyService.sendMessage(sessionId, "again");
        verify(summaryExecutor, times(2)).execute(any());
    }

    @Test
    void sendMessage_rejectedExecution_removesFromInFlightAndDoesNotThrow() {
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));
        when(agentHarnessService.runChatTurn(sessionId))
                .thenReturn(message(2L, MessageRole.assistant, "ok"));
        when(messageRepository.countUnsummarized(sessionId)).thenReturn(21L);
        doThrow(new RejectedExecutionException("full")).when(summaryExecutor).execute(any());

        assertDoesNotThrow(() -> chatService.sendMessage(sessionId, "hello"));

        reset(summaryExecutor);
        when(messageRepository.countUnsummarized(sessionId)).thenReturn(21L);
        chatService.sendMessage(sessionId, "again");
        verify(summaryExecutor).execute(any());
    }

    @Test
    void sendMessage_countUnsummarizedThrows_doesNotSubmitAndContinues() {
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));
        when(agentHarnessService.runChatTurn(sessionId))
                .thenReturn(message(2L, MessageRole.assistant, "ok"));
        when(messageRepository.countUnsummarized(sessionId))
                .thenThrow(new RuntimeException("db down"));

        ChatMessage result = chatService.sendMessage(sessionId, "hello");

        assertNotNull(result);
        verify(summaryExecutor, never()).execute(any());
    }

    // ---------- summarizeHistory ----------

    @Test
    void summarizeHistory_lessThanKeepRecent_doesNothing() {
        session.setSummaryUntilMessageId(0L);
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));
        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            messages.add(message((long) i, MessageRole.user, "msg" + i));
        }
        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);

        chatService.summarizeHistory(sessionId);

        verify(chatModel, never()).call(any(Prompt.class));
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void summarizeHistory_cutAdjustedForToolMessages_doesNothingWhenCutZero() {
        session.setSummaryUntilMessageId(0L);
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));
        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            MessageRole role = i <= 5 ? MessageRole.tool : MessageRole.user;
            messages.add(message((long) i + 1, role, "msg" + i));
        }
        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);

        chatService.summarizeHistory(sessionId);

        verify(chatModel, never()).call(any(Prompt.class));
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void summarizeHistory_normalCase_updatesSession() {
        session.setSummaryUntilMessageId(0L);
        session.setSummary("old summary");
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            messages.add(message((long) i, MessageRole.user, "msg" + i));
        }
        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);

        ChatResponse response = mock(ChatResponse.class, RETURNS_DEEP_STUBS);
        when(response.getResult().getOutput().getText()).thenReturn("new summary");
        when(chatModel.call(any(Prompt.class))).thenReturn(response);

        ChatSession freshSession = ChatSession.builder()
                .id(sessionId)
                .summaryUntilMessageId(0L)
                .summary("old summary")
                .build();
        when(sessionRepository.findById(sessionId))
                .thenReturn(Optional.of(session), Optional.of(freshSession));

        chatService.summarizeHistory(sessionId);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        String promptText = promptCaptor.getValue().getContents();
        assertTrue(promptText.contains("old summary"));
        assertTrue(promptText.contains("msg1"));

        ArgumentCaptor<ChatSession> sessionCaptor = ArgumentCaptor.forClass(ChatSession.class);
        verify(sessionRepository).save(sessionCaptor.capture());
        ChatSession saved = sessionCaptor.getValue();
        assertEquals("new summary", saved.getSummary());
        assertEquals(5L, saved.getSummaryUntilMessageId());
    }

    @Test
    void summarizeHistory_emptyHistoryText_doesNotCallModel() {
        session.setSummaryUntilMessageId(0L);
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            if (i <= 5) {
                messages.add(message((long) i, MessageRole.tool, null));
            } else {
                messages.add(message((long) i, MessageRole.user, "msg" + i));
            }
        }
        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);

        chatService.summarizeHistory(sessionId);

        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void summarizeHistory_nullModelResponse_doesNothing() {
        session.setSummaryUntilMessageId(0L);
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            messages.add(message((long) i, MessageRole.user, "msg" + i));
        }
        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);
        when(chatModel.call(any(Prompt.class))).thenReturn(null);

        chatService.summarizeHistory(sessionId);

        verify(sessionRepository, never()).save(any());
    }

    @Test
    void summarizeHistory_blankModelResponse_doesNothing() {
        session.setSummaryUntilMessageId(0L);
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            messages.add(message((long) i, MessageRole.user, "msg" + i));
        }
        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);

        ChatResponse response = mock(ChatResponse.class, RETURNS_DEEP_STUBS);
        when(response.getResult().getOutput().getText()).thenReturn("   ");
        when(chatModel.call(any(Prompt.class))).thenReturn(response);

        chatService.summarizeHistory(sessionId);

        verify(sessionRepository, never()).save(any());
    }

    @Test
    void summarizeHistory_checkpointChangedConcurrently_skipsSave() {
        session.setSummaryUntilMessageId(0L);

        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            messages.add(message((long) i, MessageRole.user, "msg" + i));
        }
        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);

        ChatResponse response = mock(ChatResponse.class, RETURNS_DEEP_STUBS);
        when(response.getResult().getOutput().getText()).thenReturn("new summary");
        when(chatModel.call(any(Prompt.class))).thenReturn(response);

        ChatSession freshSession = ChatSession.builder()
                .id(sessionId)
                .summaryUntilMessageId(10L)
                .summary("old summary")
                .build();
        when(sessionRepository.findById(sessionId))
                .thenReturn(Optional.of(session), Optional.of(freshSession));

        chatService.summarizeHistory(sessionId);

        verify(sessionRepository, never()).save(any());
    }

    @Test
    void summarizeHistory_truncatesLongContent() {
        session.setSummaryUntilMessageId(0L);
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

        String longContent = "a".repeat(2500);
        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            messages.add(message((long) i, MessageRole.user,
                    i == 1 ? longContent : "msg" + i));
        }
        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);

        ChatResponse response = mock(ChatResponse.class, RETURNS_DEEP_STUBS);
        when(response.getResult().getOutput().getText()).thenReturn("new summary");
        when(chatModel.call(any(Prompt.class))).thenReturn(response);

        ChatSession freshSession = ChatSession.builder()
                .id(sessionId)
                .summaryUntilMessageId(0L)
                .summary("old summary")
                .build();
        when(sessionRepository.findById(sessionId))
                .thenReturn(Optional.of(session), Optional.of(freshSession));

        chatService.summarizeHistory(sessionId);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        String prompt = promptCaptor.getValue().getContents();
        assertTrue(prompt.contains("a".repeat(2000) + "...[обрезано]"));
    }

    @Test
    void summarizeHistory_toolTextContent_doesNothing() {
        session.setSummaryUntilMessageId(0L);
        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 19; i++) {
            messages.add(ChatMessage.builder()
                    .id((long) i)
                    .session(session)
                    .role(MessageRole.tool)
                    .content("Добавлено то-то:")
                    .build());
        }
        for (int i = 20; i <= 23; i++) {
            messages.add(message((long) i, MessageRole.assistant, "msg" + i));
        }

        when(messageRepository.findMessagesAfterId(eq(sessionId), eq(0L), eq(Limit.of(40))))
                .thenReturn(messages);

        chatService.summarizeHistory(sessionId);

        verify(chatModel, never()).call(any(Prompt.class));

        verify(sessionRepository, never()).save(any());
    }
    // ---------- прочие методы ----------

    @Test
    void getSession_notFound_throws() {
        when(sessionRepository.findById(anyLong())).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> chatService.getSession(99L));
    }

    @Test
    void createSession_defaultTitle() {
        User user = new User();
        user.setId(1L);
        when(userService.getDefaultUser()).thenReturn(user);
        when(sessionRepository.save(any(ChatSession.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        assertEquals("Новый диалог", chatService.createSession(null).getTitle());
        assertEquals("Новый диалог", chatService.createSession("   ").getTitle());
        assertEquals("Custom", chatService.createSession("Custom").getTitle());
    }
}