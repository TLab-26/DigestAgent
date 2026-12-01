package com.digest.agent.service;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

@Slf4j
@Service
public class ChatService {

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final UserService userService;
    private final AgentHarnessService agentHarnessService;
    private final TransactionOperations transactionOperations;
    private final ChatModel chatModel;
    private final Executor summaryExecutor;

    private static final int KEEP_RECENT     = 20;
    private static final int SUMMARY_TRIGGER = 20;
    private static final int SUMMARY_BATCH   = 40;
    private final Set<Long> summariesInFlight = ConcurrentHashMap.newKeySet();

    public ChatService(
            ChatSessionRepository sessionRepository,
            ChatMessageRepository messageRepository,
            UserService userService,
            AgentHarnessService agentHarnessService,
            TransactionOperations transactionOperations,
            ChatModel chatModel,
            @Qualifier("summaryExecutor") Executor summaryExecutor
    ) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.userService = userService;
        this.agentHarnessService = agentHarnessService;
        this.transactionOperations = transactionOperations;
        this.chatModel = chatModel;
        this.summaryExecutor = summaryExecutor;
    }

    @Transactional(readOnly = true)
    public List<ChatSession> getSessions() {
        User user = userService.getDefaultUser();
        return sessionRepository.findByUserIdOrderByUpdatedAtDesc(user.getId());
    }

    @Transactional
    public ChatSession createSession(String title) {
        User user = userService.getDefaultUser();
        ChatSession session = ChatSession.builder()
                .user(user)
                .title(title == null || title.isBlank() ? "Новый диалог" : title)
                .build();
        return sessionRepository.save(session);
    }

    @Transactional(readOnly = true)
    public ChatSession getSession(Long id) {
        return sessionRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Сессия не найдена: " + id));
    }

    @Transactional(readOnly = true)
    public List<ChatMessage> getMessages(Long sessionId) {
        getSession(sessionId);
        return messageRepository.findBySessionIdOrderByCreatedAtAsc(sessionId);
    }

    public ChatMessage sendMessage(Long sessionId, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Сообщение не может быть пустым");
        }

        // Сохраняем сообщение пользователя в короткой транзакции до обращения к LLM
        transactionOperations.executeWithoutResult(status -> {
            ChatSession session = sessionRepository.findById(sessionId)
                    .orElseThrow(() -> new IllegalArgumentException("Сессия не найдена: " + sessionId));
            messageRepository.save(ChatMessage.builder()
                    .session(session)
                    .role(MessageRole.user)
                    .content(content.trim())
                    .build());
        });
        try {
            ChatMessage response = agentHarnessService.runChatTurn(sessionId);
            triggerSummarizationIfNeeded(sessionId);
            return response;
        } catch (Exception e) {
            log.error("Ошибка вызова Agent Harness для сессии {}: {}", sessionId, e.getMessage(), e);
            throw new RuntimeException("Не удалось получить ответ: " + e.getMessage(), e);
        }
    }

    private void triggerSummarizationIfNeeded(Long sessionId) {
        long unsummarized;
        try {
            unsummarized = messageRepository.countUnsummarized(sessionId);
        } catch (Exception e) {
            log.warn("Сессия {}: не удалось посчитать несжатые: {}", sessionId, e.getMessage());
            return;
        }
        if (unsummarized <= SUMMARY_TRIGGER) {
            return;
        }

        if (!summariesInFlight.add(sessionId)) {
            log.debug("Сессия {}: суммаризация уже выполняется, пропуск", sessionId);
            return;
        }

        try {
            summaryExecutor.execute(() -> {
                try {
                    summarizeHistory(sessionId);
                } catch (Exception e) {
                    log.error("Сессия {}: ошибка суммаризации: {}", sessionId, e.getMessage(), e);
                } finally {
                    summariesInFlight.remove(sessionId);
                }
            });
        } catch (RejectedExecutionException e) {
            summariesInFlight.remove(sessionId);
            log.warn("Сессия {}: суммаризация отклонена — очередь переполнена", sessionId);
        }
    }

    public void summarizeHistory(Long sessionId) {
        try {
            ChatSession session = sessionRepository.findById(sessionId).orElseThrow();
            Long lastSummarizedId = session.getSummaryUntilMessageId();

            List<ChatMessage> messages = messageRepository.findMessagesAfterId(
                    sessionId, lastSummarizedId, Limit.of(SUMMARY_BATCH));

            if (messages.size() <= KEEP_RECENT) {
                return;
            }

            int cut = messages.size() - KEEP_RECENT;

            while (cut > 0 && messages.get(cut).getRole() == MessageRole.tool) {
                cut--;
            }
            if (cut <= 0) {
                Long newCheckpointId = messages.get(messages.size() - KEEP_RECENT - 1).getId();
                sessionRepository.updateSummaryUntilMessageId(sessionId,newCheckpointId);
                return;
            }
            List<ChatMessage> toSummarize = messages.subList(0, cut);

            StringBuilder historyText = new StringBuilder();
            for (ChatMessage m : toSummarize) {
                if (m.getRole() == MessageRole.user || m.getRole() == MessageRole.assistant) {
                    if (m.getContent() != null && !m.getContent().isBlank()) {
                        String content = m.getContent();
                        if (content.length() > 2000) {
                            content = content.substring(0, 2000) + "...[обрезано]";
                        }
                        historyText.append(m.getRole()).append(": ").append(content).append("\n");
                    }
                }
            }
            if (historyText.isEmpty()) {
                return;
            }

            String oldSummary = session.getSummary() == null ? "" : session.getSummary();
            String promptText = String.format("""
            Обнови краткое резюме диалога.
            Старое резюме:
            %s

            Новые сообщения, которые нужно добавить в резюме:
            %s

            Напиши только обновленное резюме, сохранив ключевые факты и контекст. Без лишних слов.
            """, oldSummary, historyText);

            var response = chatModel.call(new Prompt(promptText));
            if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
                log.warn("Сессия {}: пустой ответ модели при сжатии", sessionId);
                return;
            }
            String newSummary = response.getResult().getOutput().getText();
            if (newSummary == null || newSummary.isBlank()) {
                log.warn("Сессия {}: пустой текст ответа при сжатии", sessionId);
                return;
            }

            Long newCheckpointId = toSummarize.get(toSummarize.size() - 1).getId();

            int updated = sessionRepository.updateSummaryIfNewer(sessionId, newCheckpointId, newSummary);
            if (updated == 0) {
                log.info("Сессия {}: чекпоинт уже сдвинут вперёд, запись пропущена", sessionId);
                return;
            }

            log.info("Сессия {}: сжато {} сообщений, чекпоинт {} → {}",
                    sessionId, toSummarize.size(), lastSummarizedId, newCheckpointId);
        } catch (Exception e) {
            log.error("Сессия {}: ошибка сжатия истории: {}", sessionId, e.getMessage(), e);
        }
    }
}