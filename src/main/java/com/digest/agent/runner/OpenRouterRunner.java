package com.digest.agent.runner;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openrouter.runner.enabled", havingValue = "true", matchIfMissing = true)
public class OpenRouterRunner implements CommandLineRunner {

    private final ChatModel chatModel;

    @Override
    public void run(String... args) {
        log.info("==================================================================");
        log.info(">> Запуск вызова модели OpenRouter через Spring AI...");
        log.info("==================================================================");

        String prompt = "Привет! Представься кратко и назови 3 главных преимущества использования ИИ-агентов для дайджестов новостей и задач.";

        try {
            log.info("Отправка промпта в OpenRouter: \"{}\"", prompt);
            long startTime = System.currentTimeMillis();

            String response = chatModel.call(prompt);

            long duration = System.currentTimeMillis() - startTime;
            log.info("==================================================================");
            log.info(">> Ответ от модели OpenRouter (время ответа: {} мс):", duration);
            log.info("{}", response);
            log.info("==================================================================");
        } catch (Exception e) {
            log.error("Ошибка при выполнении запроса к OpenRouter: {}", e.getMessage(), e);
        }
    }
}
