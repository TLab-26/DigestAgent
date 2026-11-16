package com.digest.agent.service;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.repository.ChatMessageRepository;
import com.digest.agent.repository.ChatSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final UserService userService;
    private final AgentHarnessService agentHarnessService;
    private final TransactionOperations transactionOperations;
    private final ChatModel chatModel;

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
        triggerSummarizationIfNeeded(sessionId);
        try {
            return agentHarnessService.runChatTurn(sessionId);
        } catch (Exception e) {
            log.error("Ошибка вызова Agent Harness для сессии {}: {}", sessionId, e.getMessage(), e);
            throw new RuntimeException("Не удалось получить ответ: " + e.getMessage(), e);
        }
    }

    private void triggerSummarizationIfNeeded(Long sessionId) {
        long count = messageRepository.countBySessionId(sessionId);
        if (count > 20 && (count % 5 == 0)) {
            CompletableFuture.runAsync(() -> summarizeHistory(sessionId));
        }
    }

    public void summarizeHistory(Long sessionId) {
        SummarySnapshot snapshot;
        try {
            snapshot = transactionOperations.execute(status -> {
                ChatSession s = sessionRepository.findById(sessionId).orElseThrow();
                Long lastSummarizedId = s.getSummaryUntilMessageId();

                List<ChatMessage> afterIdMessages = messageRepository.findMessagesAfterId(
                        sessionId, lastSummarizedId, PageRequest.of(0, 40)
                );

                if (afterIdMessages.size() <= 20) return null;

                List<ChatMessage> toSum = new ArrayList<>(
                        afterIdMessages.subList(0, afterIdMessages.size() - 20)
                );

                return new SummarySnapshot(toSum, s.getSummary());
            });
        } catch (Exception e) {
            log.error("Ошибка чтения данных для резюме сессии {}: {}", sessionId, e.getMessage());
            return;
        }

        if (snapshot == null) return;

        try {
            StringBuilder historyText = new StringBuilder();
            for (ChatMessage m : snapshot.toSummarize()) {
                if (m.getRole() == MessageRole.user || (m.getRole() == MessageRole.assistant && m.getContent() != null)) {
                    historyText.append(m.getRole()).append(": ").append(m.getContent()).append("\n");
                }
            }

            String oldSummary = snapshot.oldSummary() == null ? "" : snapshot.oldSummary();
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
                log.warn("Модель вернула пустой ответ при сжатии сессии {}", sessionId);
                return;
            }
            String newSummary = response.getResult().getOutput().getText();

            if (newSummary == null || newSummary.isBlank()) {
                log.warn("Модель вернула пустой текст при сжатии сессии {}", sessionId);
                return;
            }

            Long newLastSummarizedId = snapshot.toSummarize().get(snapshot.toSummarize().size() - 1).getId();

            transactionOperations.executeWithoutResult(status -> {
                ChatSession s = sessionRepository.findById(sessionId).orElseThrow();
                s.setSummary(newSummary);
                s.setSummaryUntilMessageId(newLastSummarizedId);
                sessionRepository.save(s);
            });

            log.info("Сессия {}: резюме обновлено. Чекпоинт сдвинут до ID {}", sessionId, newLastSummarizedId);

        } catch (Exception e) {
            log.error("Не удалось получить резюме от LLM для сессии {}: {}", sessionId, e.getMessage());
        }
    }

    private record SummarySnapshot(List<ChatMessage> toSummarize, String oldSummary) {}
}
