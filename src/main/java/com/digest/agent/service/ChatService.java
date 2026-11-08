package com.digest.agent.service;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.repository.ChatMessageRepository;
import com.digest.agent.repository.ChatSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final UserService userService;
    private final ChatClient chatClient;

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

    @Transactional
    public ChatMessage sendMessage(Long sessionId, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Сообщение не может быть пустым");
        }
        ChatSession session = getSession(sessionId);

        // Сохранение сообщения пользователя
        messageRepository.save(ChatMessage.builder()
                .session(session)
                .role(MessageRole.user)
                .content(content.trim())
                .build());

        // Последние 20 сообщений с текущим в хронологическом порядке
        List<ChatMessage> last = messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(sessionId);
        Collections.reverse(last);

        List<Message> aiMessages = new ArrayList<>();
        for (ChatMessage m : last) {
            Message am = toAiMessage(m);
            if (am != null) aiMessages.add(am);
        }

        // Вызов модели
        log.info("Сессия {}: отправка {} сообщений в модель", sessionId, aiMessages.size());
        String response;
        try {
            response = chatClient.prompt()
                    .messages(aiMessages)
                    .call()
                    .content();
        } catch (Exception e) {
            log.error("Ошибка вызова модели: {}", e.getMessage(), e);
            throw new RuntimeException("Не удалось получить ответ: " + e.getMessage(), e);
        }
        if (response == null || response.isBlank()) response = "(пустой ответ модели)";

        // Сохранение сообщения модели
        ChatMessage assistantMsg = messageRepository.save(ChatMessage.builder()
                .session(session)
                .role(MessageRole.assistant)
                .content(response)
                .build());

        session.setUpdatedAt(Instant.now());
        sessionRepository.save(session);

        return assistantMsg;
    }

    private Message toAiMessage(ChatMessage m) {
        if (m.getContent() == null || m.getContent().isBlank()) return null;
        return switch (m.getRole()) {
            case user -> new UserMessage(m.getContent());
            case assistant -> new AssistantMessage(m.getContent());
            case system -> new SystemMessage(m.getContent());
            case tool -> null;
        };
    }
}
