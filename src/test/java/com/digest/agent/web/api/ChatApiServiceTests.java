package com.digest.agent.web.api;

import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.service.ChatService;
import com.digest.agent.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.TransactionStatus;

import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatApiServiceTests {

    private static final String FAILED_MESSAGE =
            "Не удалось получить ответ агента. Проверьте историю перед новой отправкой: "
                    + "часть действий могла выполниться.";

    private final ChatSessionRepository sessionRepository = mock(ChatSessionRepository.class);
    private final ChatMessageRepository messageRepository = mock(ChatMessageRepository.class);
    private final UserService userService = mock(UserService.class);
    private final AgentHarnessService harness = mock(AgentHarnessService.class);
    private final ChatService chatService = mock(ChatService.class);
    private final HistoryQuery historyQuery = mock(HistoryQuery.class);
    private final TransactionOperations transactions = mock(TransactionOperations.class);
    private final Executor executor = Runnable::run;

    private final ChatApiService service = new ChatApiService(sessionRepository, messageRepository,
            userService, harness, chatService, historyQuery, transactions, executor);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void runTransactionsInline() {
        when(transactions.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<Object> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        doAnswer(invocation -> {
            Consumer<TransactionStatus> consumer = invocation.getArgument(0);
            consumer.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
    }

    @Test
    void successfulTurnFinishesRequestAndTriggersSummarization() {
        UUID requestId = UUID.randomUUID();

        service.process(5L, requestId, 100L);

        verify(messageRepository).updateRequestStatus(5L, requestId, "running");
        verify(harness).runChatTurn(5L, requestId);
        verify(messageRepository).finishRequest(5L, requestId, true, "succeeded", null, null);
        verify(chatService).triggerSummarizationIfNeeded(5L);
    }

    @Test
    void errorFromHarnessKeepsRequestClosedAndRethrows() {
        UUID requestId = UUID.randomUUID();
        when(harness.runChatTurn(5L, requestId)).thenThrow(new AssertionError("JNI failure"));

        assertThrows(AssertionError.class, () -> service.process(5L, requestId, 100L));

        verify(messageRepository).finishRequest(5L, requestId, true, "failed", "AGENT_FAILED", FAILED_MESSAGE);
        verifyNoInteractions(chatService);
    }

    @Test
    void statusUpdateFailureStillClosesRequest() {
        UUID requestId = UUID.randomUUID();
        doThrow(new IllegalStateException("db down"))
                .when(messageRepository).updateRequestStatus(5L, requestId, "running");

        service.process(5L, requestId, 100L);

        verify(messageRepository).finishRequest(5L, requestId, true, "failed", "AGENT_FAILED", FAILED_MESSAGE);
        verifyNoInteractions(harness);
        verifyNoInteractions(chatService);
    }
}
