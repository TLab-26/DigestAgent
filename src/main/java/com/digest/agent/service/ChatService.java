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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final UserService userService;
    private final AgentHarnessService agentHarnessService;
    private final TransactionOperations transactionOperations;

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
            return agentHarnessService.runChatTurn(sessionId);
        } catch (Exception e) {
            log.error("Ошибка вызова Agent Harness для сессии {}: {}", sessionId, e.getMessage(), e);
            throw new RuntimeException("Не удалось получить ответ: " + e.getMessage(), e);
        }
    }
}
