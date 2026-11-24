package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.exception.DigestGenerationException;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.embedding.DigestHistoryService;
import com.digest.agent.service.DigestGenerationService;
import com.digest.agent.service.DigestService;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Внутренние инструменты Agent Harness, доступные модели через Spring AI {@code @Tool}.
 */
@Component
@RequiredArgsConstructor
public class DigestAgentTools {

    public static final String CTX_USER_ID = "userId";
    public static final String CTX_TIMEZONE = "timezone";

    private final McpServerRepository mcpServerRepository;
    private final UserRepository userRepository;
    private final TransactionOperations transactionOperations;
    private final DigestHistoryService digestHistoryService;
    private final DigestGenerationService digestGenerationService;

    @Tool(name = "generate_digest", description = """
            Подготавливает и сохраняет разовую сводку из подключённых MCP-источников по запросу пользователя.
            Вызывай для новой сводки без расписания. Для вопросов по сохранённым сводкам используй search_digest_history.
            """)
    public String generateDigest(
            @ToolParam(description = "Что должно попасть в сводку") String request,
            @ToolParam(required = false, description = "ID выбранных MCP-источников") List<Long> mcpServerIds,
            ToolContext toolContext) {
        try {
            var digest = digestGenerationService.generate(requireUserId(toolContext), request, mcpServerIds);
            return digest.getContent() + "\n\n[" + digest.getTitle() + "]("
                    + DigestService.DIGEST_PATH + "/" + digest.getId() + ")";
        } catch (DigestGenerationException exception) {
            return exception.getMessage();
        }
    }

    @Tool(name = "search_digest_history", description = """
            Ищет сведения в ранее сохранённых сводках пользователя. Вызывай для вопросов по истории сводок.
            В ответе укажи даты и подписки найденных сводок и вставь их digestPath как Markdown-ссылки.
            При partial объясни, что часть сводок пока недоступна. При ok с пустым matches сообщи,
            что подходящих сведений нет. При error сообщи о сбое.
            """)
    public Object searchDigestHistory(
            @ToolParam(description = "Текст вопроса пользователя по истории сводок") String query,
            @ToolParam(required = false, description = "Начало периода YYYY-MM-DD включительно") String from,
            @ToolParam(required = false, description = "Конец периода YYYY-MM-DD исключительно") String until,
            ToolContext toolContext) {
        Long userId;
        ZoneId timezone;
        try {
            userId = requireUserId(toolContext);
            Object rawZone = toolContext.getContext().get(CTX_TIMEZONE);
            if (userId <= 0 || !(rawZone instanceof String zone)) {
                return noContext();
            }
            timezone = ZoneId.of(zone);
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
            return digestHistoryService.search(userId, timezone, query, fromDate, untilDate);
        } catch (EmbeddingOperationException exception) {
            String message = switch (exception.getCode()) {
                case STORAGE_ERROR -> "Не удалось прочитать историю сводок.";
                case INVALID_EMBEDDING -> "Модель векторизации вернула некорректный результат.";
                case EMBEDDING_UNAVAILABLE -> exception.isRetryable()
                        ? "Модель векторизации временно недоступна. Попробуйте позже."
                        : "Модель векторизации недоступна.";
            };
            return new SearchError("error", exception.getCode().name(), message, exception.isRetryable(), null);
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
        return new SearchError("error", "NO_CONTEXT", "Не удалось получить данные текущей сессии.", false, null);
    }

    private SearchError invalidInput(String field, String message) {
        return new SearchError("error", "INVALID_INPUT", "Проверьте аргументы вызова.", false,
                List.of(new ErrorDetail(field, message)));
    }

    public record SearchError(String status, String code, String message, boolean retryable,
                              @JsonInclude(JsonInclude.Include.NON_NULL) List<ErrorDetail> details) {}

    public record ErrorDetail(String field, String message) {}
}
