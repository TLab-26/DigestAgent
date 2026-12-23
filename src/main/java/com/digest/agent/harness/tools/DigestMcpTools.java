package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.mcp.McpSourceClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Инструмент {@code list_updates} для обращения к активным MCP-источникам подписки во время генерации сводки.
 */
@Slf4j
public class DigestMcpTools {

    private final List<McpServer> activeServers;
    private final McpSourceClient client;
    private final ObjectMapper json;
    private final ZoneId timezone;

    public DigestMcpTools(List<McpServer> activeServers, McpSourceClient client, ObjectMapper json, ZoneId timezone) {
        this.activeServers = activeServers == null ? List.of() : List.copyOf(activeServers);
        this.client = client;
        this.json = json;
        this.timezone = timezone == null ? ZoneId.of("Europe/Moscow") : timezone;
    }

    @Tool(name = "list_updates",
            description = "Запрашивает обновления из активных MCP-источников текущей подписки за указанный период. "
                    + "Если source не указан, опрашиваются все активные источники подписки.")
    public String listUpdates(
            @ToolParam(description = "Начало периода в ISO-8601 (например, 2026-12-01T00:00:00Z или 2026-12-01)")
            String from,
            @ToolParam(description = "Конец периода в ISO-8601 (например, 2026-12-08T00:00:00Z или 2026-12-08)")
            String to,
            @ToolParam(required = false, description = "Необязательное имя или ID конкретного источника из текущей подписки")
            String source
    ) {
        Instant fromInstant;
        Instant toInstant;
        try {
            fromInstant = parseBoundary(from, true);
            toInstant = parseBoundary(to, false);
        } catch (DateTimeException exception) {
            return errorJson("Некорректный формат дат периода: " + exception.getMessage());
        }
        if (toInstant.isBefore(fromInstant)) {
            return errorJson("Некорректный период: дата to раньше from.");
        }

        List<McpServer> targets = resolveTargets(source);
        if (targets.isEmpty()) {
            String available = activeServers.stream()
                    .map(s -> s.getName() + " (id=" + s.getId() + ")")
                    .reduce((a, b) -> a + ", " + b)
                    .orElse("нет доступных источников");
            return errorJson("Источник '" + source + "' не найден среди активных источников подписки. Доступные: " + available);
        }

        FetchResult fetched = fetchUpdates(targets, client, fromInstant, toInstant);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("from", fromInstant.toString());
        response.put("to", toInstant.toString());
        response.put("updates", fetched.updates());
        if (!fetched.unavailable().isEmpty()) {
            response.put("unavailable", fetched.unavailable());
        }
        return json.writeValueAsString(response);
    }

    public static FetchResult fetchUpdates(List<McpServer> servers, McpSourceClient client, Instant from, Instant to) {
        var arguments = Map.<String, Object>of("from", from.toString(), "to", to.toString());
        var updates = new ArrayList<Map<String, Object>>();
        var unavailable = new ArrayList<String>();
        for (McpServer server : servers) {
            try {
                var result = client.callTool(URI.create(server.getUrl()), "list_updates", arguments);
                if (Boolean.TRUE.equals(result.isError())) {
                    unavailable.add(server.getName());
                    continue;
                }
                var entry = new LinkedHashMap<String, Object>();
                entry.put("sourceId", server.getId());
                entry.put("source", server.getName());
                entry.put("content", result.content());
                entry.put("structuredContent", result.structuredContent());
                updates.add(entry);
            } catch (RuntimeException exception) {
                log.warn("Could not read MCP source {} ({})", server.getId(), server.getName());
                unavailable.add(server.getName());
            }
        }
        return new FetchResult(updates, unavailable);
    }

    private List<McpServer> resolveTargets(String source) {
        if (source == null || source.isBlank()) {
            return activeServers;
        }
        String needle = source.strip();
        String lowerNeedle = needle.toLowerCase(Locale.ROOT);
        Long idNeedle = parseLongOrNull(needle);
        return activeServers.stream()
                .filter(server -> (idNeedle != null && idNeedle.equals(server.getId()))
                        || (server.getName() != null && server.getName().toLowerCase(Locale.ROOT).equals(lowerNeedle)))
                .toList();
    }

    private Instant parseBoundary(String raw, boolean startOfDay) {
        if (raw == null || raw.isBlank()) {
            throw new DateTimeException("пустое значение даты");
        }
        String value = raw.strip();
        if (value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            LocalDate date = LocalDate.parse(value);
            LocalTime time = startOfDay ? LocalTime.MIN : LocalTime.MAX;
            return date.atTime(time).atZone(timezone).toInstant();
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            // try offset / local date-time
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ignored) {
            // try local date-time in user timezone
        }
        return LocalDateTime.parse(value).atZone(timezone).toInstant();
    }

    private Long parseLongOrNull(String value) {
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String errorJson(String message) {
        return json.writeValueAsString(Map.of("error", message));
    }

    public record FetchResult(List<Map<String, Object>> updates, List<String> unavailable) {
    }
}
