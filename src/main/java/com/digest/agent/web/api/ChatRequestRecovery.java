package com.digest.agent.web.api;

import com.digest.agent.domain.repository.ChatMessageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatRequestRecovery {

    static final String INTERRUPTED_MESSAGE =
            "Обработка запроса прервана после перезапуска сервера. "
                    + "Проверьте историю: часть действий могла выполниться.";

    private final ChatMessageRepository messageRepository;

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedRequests() {
        int recovered = messageRepository.failInterrupted(INTERRUPTED_MESSAGE);
        if (recovered > 0) {
            log.warn("После перезапуска помечено прерванных запросов: {}", recovered);
        }
    }
}
