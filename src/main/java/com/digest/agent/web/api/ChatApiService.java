package com.digest.agent.web.api;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.domain.enums.RequestStatus;
import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.service.ChatService;
import com.digest.agent.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;


import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

@Slf4j
@Service
public class ChatApiService {

    private static final int MAX_LIMIT = 100;
    private static final String AGENT_FAILED_MESSAGE =
            "Не удалось получить ответ агента. Проверьте историю перед новой отправкой: "
                    + "часть действий могла выполниться.";

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final UserService userService;
    private final AgentHarnessService harness;
    private final ChatService chatService;
    private final HistoryQuery historyQuery;
    private final TransactionOperations transactions;
    private final Executor chatExecutor;

    public ChatApiService(ChatSessionRepository sessionRepository,
                          ChatMessageRepository messageRepository,
                          UserService userService,
                          AgentHarnessService harness,
                          ChatService chatService,
                          HistoryQuery historyQuery,
                          TransactionOperations transactions,
                          @Qualifier("chatExecutor") Executor chatExecutor) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.userService = userService;
        this.harness = harness;
        this.chatService = chatService;
        this.historyQuery = historyQuery;
        this.transactions = transactions;
        this.chatExecutor = chatExecutor;
    }

    public ApiDtos.SessionDto createSession(String title) {
        User user = userService.getDefaultUser();
        String normalized = title == null ? null : title.trim();
        if (normalized != null && normalized.length() > 255) {
            throw ApiException.validation("title", "Не более 255 символов.");
        }
        ChatSession session = sessionRepository.save(ChatSession.builder()
                .user(user)
                .title(normalized == null || normalized.isEmpty() ? "Новый диалог" : normalized)
                .build());
        return toSession(session, user);
    }

    public ApiDtos.PageDto<ApiDtos.SessionDto> listSessions(Integer limit, String cursor) {
        int size = limit(limit);
        Long cursorId = cursor(cursor);
        User user = userService.getDefaultUser();
        var pageLimit = Limit.of(size + 1);
        List<ChatSession> found = cursorId == null
                ? sessionRepository.findByUserIdOrderByIdDesc(user.getId(), pageLimit)
                : sessionRepository.findByUserIdAndIdLessThanOrderByIdDesc(user.getId(), cursorId, pageLimit);
        boolean hasNext = found.size() > size;
        List<ChatSession> page = hasNext ? found.subList(0, size) : found;
        List<ApiDtos.SessionDto> items = new ArrayList<>(page.size());
        for (ChatSession session : page) {
            items.add(toSession(session, user));
        }
        String next = hasNext && !page.isEmpty() ? page.get(page.size() - 1).getId().toString() : null;
        return new ApiDtos.PageDto<>(items, next);
    }

    public ApiDtos.SessionDto getSession(Long sessionId) {
        User user = userService.getDefaultUser();
        ChatSession session = sessionRepository.findByIdAndUserId(sessionId, user.getId())
                .orElseThrow(() -> ApiException.notFound("SESSION_NOT_FOUND", "Диалог не найден."));
        return toSession(session, user);
    }

    public ApiDtos.ChatRequestDto sendRequest(Long sessionId, String content) {
        if (content == null || content.isBlank()) {
            throw ApiException.validation("content", "Сообщение не должно быть пустым.");
        }
        User user = userService.getDefaultUser();
        sessionRepository.findByIdAndUserId(sessionId, user.getId())
                .orElseThrow(() -> ApiException.notFound("SESSION_NOT_FOUND", "Диалог не найден."));

        UUID requestId = UUID.randomUUID();
        ChatMessage saved;
        try {
            saved = transactions.execute(status -> {
                ChatMessage message = messageRepository.save(ChatMessage.builder()
                        .session(sessionRepository.getReferenceById(sessionId))
                        .role(MessageRole.user)
                        .content(content.trim())
                        .requestId(requestId)
                        .requestStatus(RequestStatus.queued)
                        .done(false)
                        .build());
                sessionRepository.touch(sessionId, Instant.now());
                return message;
            });
        } catch (DataIntegrityViolationException exception) {
            throw ApiException.conflict("REQUEST_IN_PROGRESS",
                    "В диалоге уже обрабатывается другое сообщение.", true);
        }

        Long messageId = saved.getId();
        try {
            chatExecutor.execute(() -> process(sessionId, requestId, messageId));
        } catch (RuntimeException rejection) {
            log.error("Не удалось поставить запрос {} сессии {} в очередь", requestId, sessionId, rejection);
            transactions.executeWithoutResult(status -> messageRepository.finishRequest(
                    sessionId, requestId, true, RequestStatus.failed.name(),
                    "AGENT_FAILED", "Не удалось запустить обработку запроса."));
        }

        return new ApiDtos.ChatRequestDto(requestId.toString(), Long.toString(sessionId), "queued",
                Long.toString(messageId), null, saved.getCreatedAt(), saved.getCreatedAt(), null);
    }

    void process(Long sessionId, UUID requestId, Long userMessageId) {
        try {
            transactions.executeWithoutResult(status ->
                    messageRepository.updateRequestStatus(sessionId, requestId, RequestStatus.running.name()));
            harness.runChatTurn(sessionId, requestId);
            transactions.executeWithoutResult(status -> {
                messageRepository.attachRequestId(sessionId, requestId, userMessageId);
                messageRepository.finishRequest(sessionId, requestId, true,
                        RequestStatus.succeeded.name(), null, null);
                sessionRepository.touch(sessionId, Instant.now());
            });
            chatService.triggerSummarizationIfNeeded(sessionId);
        } catch (Throwable error) {
            log.error("Не удалось обработать запрос {} сессии {}", requestId, sessionId, error);
            fail(sessionId, requestId, userMessageId);
            if (error instanceof Error fatal) {
                throw fatal;
            }
        }
    }

    private void fail(Long sessionId, UUID requestId, Long userMessageId) {
        try {
            transactions.executeWithoutResult(status -> {
                messageRepository.attachRequestId(sessionId, requestId, userMessageId);
                messageRepository.finishRequest(sessionId, requestId, true,
                        RequestStatus.failed.name(), "AGENT_FAILED", AGENT_FAILED_MESSAGE);
                sessionRepository.touch(sessionId, Instant.now());
            });
        } catch (RuntimeException storageFailure) {
            log.error("Не удалось закрыть запрос {} сессии {}", requestId, sessionId, storageFailure);
        }
    }

    public ApiDtos.ChatRequestDto requestStatus(Long sessionId, UUID requestId) {
        User user = userService.getDefaultUser();
        sessionRepository.findByIdAndUserId(sessionId, user.getId())
                .orElseThrow(() -> ApiException.notFound("SESSION_NOT_FOUND", "Диалог не найден."));
        ApiDtos.ChatRequestDto request = historyQuery.request(sessionId, requestId, user.getTimezone());
        if (request == null) {
            throw ApiException.notFound("REQUEST_NOT_FOUND", "Запрос не найден.");
        }
        return request;
    }

    public ApiDtos.HistoryPageDto history(Long sessionId, Long before, Long after, Integer limit) {
        if (before != null && after != null) {
            throw ApiException.validation("beforeSequence", "Передайте только один курсор.");
        }
        User user = userService.getDefaultUser();
        sessionRepository.findByIdAndUserId(sessionId, user.getId())
                .orElseThrow(() -> ApiException.notFound("SESSION_NOT_FOUND", "Диалог не найден."));
        return historyQuery.history(sessionId, before, after, limit(limit), user);
    }

    private ApiDtos.SessionDto toSession(ChatSession session, User user) {
        return new ApiDtos.SessionDto(session.getId().toString(), session.getTitle(),
                session.getCreatedAt(), session.getUpdatedAt(), user.getTimezone(),
                historyQuery.latestRequest(session.getId(), user.getTimezone()));
    }

    static int limit(Integer limit) {
        if (limit == null) {
            return 50;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw ApiException.validation("limit", "Укажите целое число от 1 до 100.");
        }
        return limit;
    }

    static Long cursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            long value = Long.parseLong(cursor);
            if (value <= 0) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR",
                    "Не удалось загрузить следующую страницу списка.", false,
                    List.of(new ApiDtos.ApiErrorDetail("cursor",
                            "Курсор недействителен. Запросите первую страницу без курсора.")));
        }
    }
}
