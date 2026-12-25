package com.digest.agent.harness.tools;

import java.lang.reflect.Type;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.execution.ToolCallResultConverter;
import org.springframework.stereotype.Component;

import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.service.DigestGenerator;
import com.digest.agent.service.DigestPeriod;
import com.digest.agent.service.DigestService;
import com.digest.agent.web.DigestRoutes;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class OneTimeDigestTools {
    public static final String NAME = "create_one_time_digest";

    private final McpServerRepository serverRepository;
    private final UserRepository userRepository;
    private final DigestGenerator generator;
    private final DigestService digestService;

    @Tool(name = NAME, returnDirect = true, resultConverter = MarkdownResult.class,
            description = """
                    Собирает свежие данные MCP, создаёт и сохраняет одну сводку без расписания.
                    Вызывай отдельно, один раз для всех выбранных источников. Не используй для подписок
                    и вопросов по истории. Без параметров периода берутся последние 24 часа.
                    """)
    public String createOneTimeDigest(
            @ToolParam(description = "Короткое название сводки, до 255 символов") String title,
            @ToolParam(description = "Тема, фильтры и формат сводки по запросу пользователя") String prompt,
            @ToolParam(description = "ID выбранных источников пользователя из list_mcp_servers") List<Long> mcpServerIds,
            @ToolParam(required = false, description = "За последние N часов, например 72 за три дня. Без from и to.")
            Integer lastHours,
            @ToolParam(required = false, description = "Начало периода включительно, дата или время ISO 8601 в зоне пользователя")
            String from,
            @ToolParam(required = false, description = "Конец включительно, дата или время ISO 8601. Без to берётся текущий момент")
            String to,
            ToolContext context) {
        if (context == null || !(context.getContext().get(DigestAgentTools.CTX_USER_ID) instanceof Number id)
                || id.longValue() <= 0 || !(context.getContext().get(DigestAgentTools.CTX_TIMEZONE) instanceof String zone)) {
            return "Не удалось определить пользователя и часовой пояс текущей сессии.";
        }
        if (title == null || title.isBlank() || title.length() > 255 || prompt == null || prompt.isBlank()) {
            return "Уточните тему и короткое название сводки.";
        }
        if (mcpServerIds == null || mcpServerIds.isEmpty()
                || mcpServerIds.stream().anyMatch(sourceId -> sourceId == null || sourceId <= 0)) {
            return "Выберите хотя бы один подключённый источник для сводки.";
        }
        DigestPeriod period;
        try {
            period = DigestPeriod.resolve(lastHours, from, to, ZoneId.of(zone), Instant.now());
        } catch (DateTimeException exception) {
            return "Уточните период сводки. Укажите число часов больше нуля или даты начала и окончания по порядку.";
        }

        long userId = id.longValue();
        var ids = new LinkedHashSet<>(mcpServerIds);
        var servers = serverRepository.findByUserIdAndIdIn(userId, ids);
        if (servers.size() != ids.size()) {
            return "Не все выбранные источники подключены. Уточните список источников для сводки.";
        }
        var user = userRepository.findById(userId);
        if (user.isEmpty()) {
            return "Не удалось определить пользователя текущей сессии.";
        }
        Optional<String> content;
        try {
            content = generator.generateFromSources(userId, servers, prompt.strip(), period);
        } catch (RuntimeException exception) {
            log.warn("Не удалось сформировать разовую сводку ({})", exception.getClass().getSimpleName());
            return "Не удалось сформировать текст сводки. Попробуйте позже.";
        }
        if (content.isEmpty()) {
            return "Не удалось собрать сводку. Все выбранные источники недоступны.";
        }
        try {
            var digest = digestService.save(user.get(), null, title.strip(), content.get());
            return digest.getContent() + "\n\n[Открыть сводку](" + DigestRoutes.path(digest.getId()) + ")";
        } catch (RuntimeException exception) {
            log.warn("Не удалось сохранить разовую сводку ({})", exception.getClass().getSimpleName());
            return "Не удалось сохранить сводку. Попробуйте позже.";
        }
    }

    // При returnDirect текст попадает прямо в чат. Стандартный конвертер экранирует его как JSON.
    public static final class MarkdownResult implements ToolCallResultConverter {
        @Override
        public String convert(Object result, Type returnType) {
            return (String) result;
        }
    }
}
