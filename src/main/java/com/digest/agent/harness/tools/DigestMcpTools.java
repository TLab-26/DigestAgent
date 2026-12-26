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
import java.util.Comparator;
import java.util.IdentityHashMap;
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
    private final Map<McpServer, List<TimeRange>> fetchedPeriods = new IdentityHashMap<>();

    public DigestMcpTools(List<McpServer> activeServers, McpSourceClient client, ObjectMapper json, ZoneId timezone) {
        this.activeServers = activeServers == null ? List.of() : List.copyOf(activeServers);
        this.client = client;
        this.json = json;
        this.timezone = timezone == null ? ZoneId.of("Europe/Moscow") : timezone;
    }

    @Tool(name = "list_updates",
            description = "Запрашивает обновления из активных MCP-источников текущей подписки за указанный период. "
                    + "Если sourceId и source не указаны, опрашиваются все активные источники подписки. "
                    + "Для выбора одного источника передай sourceId или уникальное название в source.")
    public String listUpdates(
            @ToolParam(description = "Начало периода в ISO-8601 (например, 2026-12-01T00:00:00Z или 2026-12-01)")
            String from,
            @ToolParam(description = "Конец периода в ISO-8601 (например, 2026-12-08T00:00:00Z или 2026-12-08)")
            String to,
            @ToolParam(required = false, description = "Необязательный числовой ID конкретного источника из текущей подписки")
            Long sourceId,
            @ToolParam(required = false, description = "Необязательное название конкретного источника из текущей подписки")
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

        TargetResolution resolution = resolveTargets(sourceId, source);
        if (resolution.error() != null) {
            return errorJson(resolution.error());
        }

        FetchResult fetched = fetchUpdates(resolution.targets(), client, fromInstant, toInstant);
        recordFetchedPeriod(fetched.succeededServers(), fromInstant, toInstant);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("from", fromInstant.toString());
        response.put("to", toInstant.toString());
        response.put("updates", fetched.updates());
        if (!fetched.unavailable().isEmpty()) {
            response.put("unavailable", fetched.unavailable());
        }
        return json.writeValueAsString(response);
    }

    public boolean coversPeriod(McpServer server, Instant from, Instant to) {
        if (server == null || from == null || to == null || to.isBefore(from)) {
            return false;
        }
        List<TimeRange> ranges;
        synchronized (fetchedPeriods) {
            List<TimeRange> recorded = fetchedPeriods.get(server);
            if (recorded == null || recorded.isEmpty()) {
                return false;
            }
            ranges = List.copyOf(recorded);
        }
        List<TimeRange> relevant = ranges.stream()
                .filter(range -> !range.to().isBefore(from) && !range.from().isAfter(to))
                .sorted(Comparator.comparing(TimeRange::from).thenComparing(TimeRange::to))
                .toList();
        if (relevant.isEmpty() || relevant.getFirst().from().isAfter(from)) {
            return false;
        }
        Instant coveredUntil = from;
        for (TimeRange range : relevant) {
            if (range.from().isAfter(coveredUntil)) {
                return false;
            }
            if (range.to().isAfter(coveredUntil)) {
                coveredUntil = range.to();
            }
            if (!coveredUntil.isBefore(to)) {
                return true;
            }
        }
        return !coveredUntil.isBefore(to);
    }

    public static String formatSourceLabel(McpServer server) {
        return server.getId() == null ? server.getName() : server.getName() + " (id=" + server.getId() + ")";
    }

    public static FetchResult fetchUpdates(List<McpServer> servers, McpSourceClient client, Instant from, Instant to) {
        var arguments = Map.<String, Object>of("from", from.toString(), "to", to.toString());
        var updates = new ArrayList<Map<String, Object>>();
        var succeededServers = new ArrayList<McpServer>();
        var unavailableServers = new ArrayList<McpServer>();
        for (McpServer server : servers) {
            try {
                var result = client.callTool(URI.create(server.getUrl()), server.getApiKey(), "list_updates", arguments);
                if (Boolean.TRUE.equals(result.isError())) {
                    unavailableServers.add(server);
                    continue;
                }
                var entry = new LinkedHashMap<String, Object>();
                entry.put("sourceId", server.getId());
                entry.put("source", server.getName());
                entry.put("content", result.content());
                entry.put("structuredContent", result.structuredContent());
                updates.add(entry);
                succeededServers.add(server);
            } catch (RuntimeException exception) {
                log.warn("Could not read MCP source {} ({})", server.getId(), server.getName());
                unavailableServers.add(server);
            }
        }
        return new FetchResult(updates, succeededServers, unavailableServers);
    }

    private void recordFetchedPeriod(List<McpServer> servers, Instant from, Instant to) {
        if (servers.isEmpty()) {
            return;
        }
        TimeRange range = new TimeRange(from, to);
        synchronized (fetchedPeriods) {
            for (McpServer server : servers) {
                fetchedPeriods.computeIfAbsent(server, ignored -> new ArrayList<>()).add(range);
            }
        }
    }

    private TargetResolution resolveTargets(Long sourceId, String source) {
        boolean hasName = source != null && !source.isBlank();
        if (sourceId == null && !hasName) {
            return new TargetResolution(activeServers, null);
        }
        if (sourceId != null) {
            List<McpServer> byId = activeServers.stream()
                    .filter(server -> sourceId.equals(server.getId()))
                    .toList();
            if (byId.isEmpty()) {
                return new TargetResolution(List.of(),
                        "Источник с id=" + sourceId + " не найден среди активных источников подписки. Доступные: "
                                + formatAvailable(activeServers));
            }
            if (byId.size() > 1) {
                return new TargetResolution(List.of(),
                        "Найдено несколько активных источников с id=" + sourceId + ": " + formatAvailable(byId) + ".");
            }
            McpServer matched = byId.getFirst();
            if (hasName) {
                String needle = source.strip();
                if (matched.getName() == null || !matched.getName().strip().equalsIgnoreCase(needle)) {
                    return new TargetResolution(List.of(),
                            "Указаны противоречивые параметры: sourceId=" + sourceId
                                    + " соответствует источнику '" + matched.getName() + "', а не '" + needle + "'.");
                }
            }
            return new TargetResolution(List.of(matched), null);
        }

        String needle = source.strip();
        String lowerNeedle = needle.toLowerCase(Locale.ROOT);
        List<McpServer> byName = activeServers.stream()
                .filter(server -> server.getName() != null && server.getName().toLowerCase(Locale.ROOT).equals(lowerNeedle))
                .toList();
        if (byName.isEmpty()) {
            return new TargetResolution(List.of(),
                    "Источник '" + needle + "' не найден среди активных источников подписки. Доступные: "
                            + formatAvailable(activeServers) + ". Для выбора по ID передайте sourceId.");
        }
        if (byName.size() > 1) {
            return new TargetResolution(List.of(),
                    "Найдено несколько активных источников с названием '" + needle + "': "
                            + formatAvailable(byName) + ". Укажите sourceId для однозначного выбора.");
        }
        return new TargetResolution(byName, null);
    }

    private String formatAvailable(List<McpServer> servers) {
        return servers.stream()
                .map(DigestMcpTools::formatSourceLabel)
                .reduce((a, b) -> a + ", " + b)
                .orElse("нет доступных источников");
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

    private String errorJson(String message) {
        return json.writeValueAsString(Map.of("error", message));
    }

    public record FetchResult(
            List<Map<String, Object>> updates,
            List<McpServer> succeededServers,
            List<McpServer> unavailableServers
    ) {
        public List<String> unavailable() {
            return unavailableServers.stream().map(McpServer::getName).toList();
        }
    }

    private record TimeRange(Instant from, Instant to) {
    }

    private record TargetResolution(List<McpServer> targets, String error) {
    }
}
