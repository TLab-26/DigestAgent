package com.digest.agent.runner;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.service.ChatService;
import com.digest.agent.web.DigestRoutes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "console.chat.enabled", havingValue = "true")
public class ConsoleChatRunner implements CommandLineRunner {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter
            .ofPattern("dd.MM.yyyy HH:mm")
            .withZone(ZoneId.systemDefault());

    private static final Pattern DIGEST_LINK = Pattern.compile(
            "\\[([^\\]\\n]*)\\]\\((" + Pattern.quote(DigestRoutes.ROOT) + "/[0-9]+)\\)");

    private final ChatService chatService;
    private final Environment environment;

    private String displayContent(ChatMessage message) {
        if (message.getRole() != MessageRole.assistant || message.getContent() == null) {
            return message.getContent();
        }
        String baseUrl = environment.getProperty("console.chat.base-url",
                "http://localhost:" + environment.getRequiredProperty("local.server.port")
                        + environment.getProperty("server.servlet.context-path", ""));
        return DIGEST_LINK.matcher(message.getContent()).replaceAll(match ->
                Matcher.quoteReplacement(match.group(1) + " (" + baseUrl + match.group(2) + ")"));
    }

    @Override
    public void run(String... args) {
        runConsole(new Scanner(System.in));
    }

    void runConsole(Scanner scanner) {
        System.out.println("--------------------------------------------");
        System.out.println("|               Digest Agent               |");
        System.out.println("--------------------------------------------");

        boolean running = true;
        while (running) {
            ChatSession selected = showSessionsMenu(scanner);
            if (selected == null) {
                running = false;
            } else {
                chatLoop(scanner, selected);
            }
        }
        System.out.println("\nВыход совершен");
    }

    private ChatSession showSessionsMenu(Scanner scanner) {
        while (true) {
            System.out.println();
            System.out.println("-----  Главное меню ---------");
            System.out.println("1. Открыть существующую сессию");
            System.out.println("2. Создать новую сессию");
            System.out.println("0. Выход");
            System.out.print("Выбор: ");

            if (!scanner.hasNextLine()) {
                return null;
            }
            String choice = scanner.nextLine().trim();
            switch (choice) {
                case "1" -> {
                    ChatSession s = selectSession(scanner);
                    if (s != null) return s;
                }
                case "2" -> { return createSession(scanner); }
                case "0" -> { return null; }
                default -> System.out.println("Неверный выбор, попробуйте снова.");
            }
        }
    }

    private ChatSession selectSession(Scanner scanner) {
        List<ChatSession> sessions = chatService.getSessions();
        if (sessions.isEmpty()) {
            System.out.println("Сохранённых сессий нет. Создайте новую (пункт 2).");
            return null;
        }
        System.out.println();
        System.out.println("Мои сессии");
        for (int i = 0; i < sessions.size(); i++) {
            ChatSession s = sessions.get(i);
            System.out.printf("%d. [id=%d] %s  (%s)%n",
                    i + 1, s.getId(), s.getTitle(), DATE_FMT.format(s.getUpdatedAt()));
        }
        System.out.print("Номер сессии (0 — назад): ");
        if (!scanner.hasNextLine()) {
            return null;
        }
        String line = scanner.nextLine().trim();
        try {
            int idx = Integer.parseInt(line);
            if (idx == 0) return null;
            if (idx < 1 || idx > sessions.size()) {
                System.out.println("Номер отсутсвует");
                return null;
            }
            return sessions.get(idx - 1);
        } catch (NumberFormatException e) {
            System.out.println("Введите число.");
            return null;
        }
    }

    private ChatSession createSession(Scanner scanner) {
        System.out.print("Название сессии (Enter — «Новый диалог»): ");
        if (!scanner.hasNextLine()) {
            return null;
        }
        String title = scanner.nextLine().trim();
        ChatSession session = chatService.createSession(title);
        System.out.printf("Создана сессия #%d: %s%n", session.getId(), session.getTitle());
        return session;
    }

    private void chatLoop(Scanner scanner, ChatSession session) {
        System.out.println();
        System.out.printf(" Диалог: %s (id=%d) %n", session.getTitle(), session.getId());
        System.out.println("Команды: /exit — выход в меню, /history — показать историю.");
        printHistory(session.getId());

        while (true) {
            System.out.print("\nВы: ");
            if (!scanner.hasNextLine()) {
                return;
            }
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) continue;

            if (input.equalsIgnoreCase("/exit") || input.equalsIgnoreCase("/q")) {
                System.out.println("Возврат в главное меню…");
                return;
            }
            if (input.equalsIgnoreCase("/history")) {
                printHistory(session.getId());
                continue;
            }

            try {
                System.out.print("Ассистент: ");
                ChatMessage reply = chatService.sendMessage(session.getId(), input);
                System.out.println(displayContent(reply));
            } catch (Exception e) {
                System.out.println("\n️ Ошибка: " + e.getMessage());
            }
        }
    }

    private void printHistory(Long sessionId) {
        List<ChatMessage> messages = chatService.getMessages(sessionId);
        if (messages.isEmpty()) {
            System.out.println("(История пуста. Начните диалог.)");
            return;
        }
        System.out.println(" История диалога ");
        for (ChatMessage m : messages) {
            String roleLabel = switch (m.getRole()) {
                case user -> "Вы";
                case assistant -> "Ассистент";
                case system -> "Система";
                case tool -> "Tool";
            };
            System.out.printf("[%s] %s%n", roleLabel, displayContent(m));
        }
        System.out.println();
    }
}