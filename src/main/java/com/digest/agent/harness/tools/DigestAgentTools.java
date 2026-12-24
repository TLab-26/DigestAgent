package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.embedding.DigestHistoryService;
import com.digest.agent.embedding.HistoryResponse.ErrorDetail;
import com.digest.agent.embedding.HistoryResponse.SearchError;
import com.digest.agent.embedding.HistoryResponse;
import com.digest.agent.mcp.McpRegistrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * Внутренние инструменты Agent Harness, доступные модели через Spring AI {@code @Tool}.
 */
@Component
@RequiredArgsConstructor
public class DigestAgentTools {

    public static final String CTX_USER_ID = "userId";
    public static final String CTX_TIMEZONE = "timezone";
    public static final String CTX_SESSION_ID = "sessionId";
    public static final String CTX_SCHEDULE_ID = "scheduleId";

    private final McpServerRepository mcpServerRepository;
    private final UserRepository userRepository;
    private final TransactionOperations transactionOperations;
    private final McpRegistrationService mcpRegistrationService;
    private final DigestHistoryService digestHistoryService;

    @Tool(name = "register_mcp_server",
            description = "Подключает MCP-источник по явно указанному пользователем URL (при необходимости с Bearer-токеном доступа) "
                    + "или обновляет токен уже подключённого источника. Вызывай только по просьбе подключить или обновить этот источник.")
    public String registerMcpServer(
            @ToolParam(description = "Краткое название источника") String name,
            @ToolParam(description = "Полный HTTP(S) URL MCP-эндпоинта, указанный пользователем") String url,
            @ToolParam(required = false, description = "Опциональный Bearer-токен доступа (сам токен или значение заголовка Authorization с префиксом 'Bearer ')") String apiKey,
            ToolContext toolContext) {
        var server = mcpRegistrationService.register(requireUserId(toolContext), name, url, apiKey);
        return "Источник %s [id=%d], статус: %s.".formatted(server.getName(), server.getId(), server.getStatus());
    }

    @Tool(name = "search_digest_history", description = """
            Ищет сведения в ранее сохранённых сводках пользователя. Вызывай для вопросов по истории сводок.
            В ответе укажи даты и подписки найденных сводок и вставь их digestPath как Markdown-ссылки.
            При partial объясни, что часть сводок пока недоступна. При ok с пустым matches сообщи,
            что подходящих сведений нет. При error сообщи о сбое.
            """)
    public HistoryResponse searchDigestHistory(
            @ToolParam(description = "Текст вопроса пользователя по истории сводок") String query,
            @ToolParam(required = false, description = "Начало периода YYYY-MM-DD включительно") String from,
            @ToolParam(required = false, description = "Конец периода YYYY-MM-DD исключительно") String until,
            ToolContext toolContext) {
        Long userId;
        ZoneId timezone;
        Long scheduleId = null;
        try {
            userId = requireUserId(toolContext);
            Object rawZone = toolContext.getContext().get(CTX_TIMEZONE);
            if (userId <= 0 || !(rawZone instanceof String zone)) {
                return noContext();
            }
            timezone = ZoneId.of(zone);
            if (toolContext.getContext().containsKey(CTX_SCHEDULE_ID)) {
                Object rawScheduleId = toolContext.getContext().get(CTX_SCHEDULE_ID);
                if (rawScheduleId != null) {
                    if (!(rawScheduleId instanceof Number number) || number.longValue() <= 0) {
                        return noContext();
                    }
                    scheduleId = number.longValue();
                }
            }
        } catch (IllegalStateException | DateTimeException exception) {
            return noContext();
        }
        if (!digestHistoryService.isValidQuery(query)) {
            return invalidInput("query", "Укажите непустой вопрос длиной до 384 токенов.");
        }
        LocalDate fromDate;
        LocalDate untilDate;
        try {
            fromDate = parseDate(from);
        } catch (DateTimeException exception) {
            return invalidInput("from", "Дата from должна иметь формат YYYY-MM-DD.");
        }
        try {
            untilDate = parseDate(until);
        } catch (DateTimeException exception) {
            return invalidInput("until", "Дата until должна иметь формат YYYY-MM-DD.");
        }
        if (fromDate != null && untilDate != null && !untilDate.isAfter(fromDate)) {
            return invalidInput("until", "Дата until должна быть позже from.");
        }
        try {
            return scheduleId == null
                    ? digestHistoryService.search(userId, timezone, query, fromDate, untilDate)
                    : digestHistoryService.search(userId, timezone, query, fromDate, untilDate, scheduleId);
        } catch (EmbeddingOperationException exception) {
            String message = switch (exception.getCode()) {
                case STORAGE_ERROR -> "Не удалось прочитать историю сводок.";
                case INVALID_EMBEDDING -> "Модель векторизации вернула некорректный результат.";
                case EMBEDDING_UNAVAILABLE -> exception.isRetryable()
                        ? "Модель векторизации временно недоступна. Попробуйте позже."
                        : "Модель векторизации недоступна.";
            };
            return new SearchError(exception.getCode().name(), message, exception.isRetryable(), null);
        }
    }

    @Tool(name = "list_mcp_servers",
          description = "Возвращает список подключённых пользователем MCP-серверов источников данных и их статусы")
    public String listMcpServers(ToolContext toolContext) {
        Long userId = requireUserId(toolContext);
        List<McpServer> servers = mcpServerRepository.findByUserIdOrderByCreatedAtAsc(userId);
        if (servers.isEmpty()) {
            return "Подключённых MCP-серверов пока нет.";
        }
        StringBuilder sb = new StringBuilder("Подключённые MCP-серверы:\n");
        for (McpServer server : servers) {
            sb.append("- [id=").append(server.getId()).append("] ")
                    .append(server.getName())
                    .append(" (").append(server.getUrl()).append(") — статус: ")
                    .append(server.getStatus())
                    .append('\n');
        }
        return sb.toString();
    }

    @Tool(name = "save_user_preference",
            description = "Сохраняет важный факт о пользователе (предпочтения, стек технологий, имя, город) в профиль для будущих диалогов. Вызывай ТОЛЬКО если узнал что-то действительно новое и важное.")
    public String saveUserPreference(
            @ToolParam(description = "Краткий факт о пользователе, например: 'Пишет на Java', 'Любит краткие ответы', 'Не любит длинные тире'") String fact,
            ToolContext toolContext) {

        Long userId = requireUserId(toolContext);

        transactionOperations.executeWithoutResult(status -> {
            User user = userRepository.findById(userId).orElseThrow();
            String profile = user.getProfileSummary();

            profile = (profile == null || profile.isEmpty()) ? fact : profile + "\n- " + fact;

            user.setProfileSummary(profile);
            userRepository.save(user);
        });

        return "Добавленный в память факт: " + fact;
    }

    private Long requireUserId(ToolContext toolContext) {
        if (toolContext == null || !toolContext.getContext().containsKey(CTX_USER_ID)) {
            throw new IllegalStateException("В ToolContext отсутствует userId");
        }
        Object raw = toolContext.getContext().get(CTX_USER_ID);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        throw new IllegalStateException("Некорректный тип userId в ToolContext: " + raw);
    }

    private LocalDate parseDate(String date) {
        if (date == null) {
            return null;
        }
        if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw new DateTimeException("Некорректный формат даты");
        }
        return LocalDate.parse(date);
    }

    private SearchError noContext() {
        return new SearchError("NO_CONTEXT", "Не удалось получить данные текущей сессии.", false, null);
    }

    private SearchError invalidInput(String field, String message) {
        return new SearchError("INVALID_INPUT", "Проверьте аргументы вызова.", false,
                List.of(new ErrorDetail(field, message)));
    }
}
