package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.domain.exception.DigestSaveException;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.harness.DigestGenerationRequest;
import com.digest.agent.harness.tools.DigestMcpTools;
import com.digest.agent.mcp.McpSourceClient;
import com.digest.agent.service.DigestService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Slf4j
@Component
public class DigestScheduleTask implements ScheduleTask {
    private static final ZoneId DEFAULT_TIMEZONE = ZoneId.of("Europe/Moscow");

    private final AgentHarnessService harness;
    private final DigestService digestService;
    private final McpSourceClient client;
    private final ObjectMapper json;
    private final Clock clock;

    @Autowired
    public DigestScheduleTask(AgentHarnessService harness, DigestService digestService,
                              McpSourceClient client, ObjectMapper json) {
        this(harness, digestService, client, json, Clock.systemUTC());
    }

    DigestScheduleTask(AgentHarnessService harness, DigestService digestService,
                       McpSourceClient client, ObjectMapper json, Clock clock) {
        this.harness = harness;
        this.digestService = digestService;
        this.client = client;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public void execute(Schedule schedule) {
        String content = generate(schedule);
        try {
            digestService.save(schedule.getUser(), schedule, schedule.getTitle(), content);
        } catch (RuntimeException exception) {
            throw new DigestSaveException(schedule.getId(), exception);
        }
    }

    private String generate(Schedule schedule) {
        Instant to = Instant.now(clock).truncatedTo(ChronoUnit.SECONDS);
        int periodHours = schedule.getPeriodHours() > 0 ? schedule.getPeriodHours() : Schedule.DEFAULT_PERIOD_HOURS;
        Instant from = to.minus(Duration.ofHours(periodHours));
        Long userId = schedule.getUser() == null ? null : schedule.getUser().getId();
        ZoneId zone = resolveZoneId(schedule.getUser() == null ? null : schedule.getUser().getTimezone());

        if (schedule.getMcpServers().isEmpty()) {
            return harness.generateDigest(new DigestGenerationRequest(
                    userId, zone, schedule.getId(), schedule.getTitle(), schedule.getPromptTemplate(),
                    from, to, periodHours, null, List.of(), List.of()
            ));
        }

        List<McpServer> sortedServers = schedule.getMcpServers().stream()
                .sorted(Comparator.comparing(McpServer::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        var activeServers = new ArrayList<McpServer>();
        var excludedUnavailable = new ArrayList<String>();
        for (McpServer server : sortedServers) {
            if (server.getStatus() != McpStatus.ACTIVE
                    || server.getUser() == null
                    || userId == null
                    || !userId.equals(server.getUser().getId())) {
                excludedUnavailable.add(server.getName());
                continue;
            }
            activeServers.add(server);
        }

        DigestMcpTools.FetchResult fetched = DigestMcpTools.fetchUpdates(activeServers, client, from, to);

        if (fetched.updates().isEmpty()) {
            throw new IllegalStateException("Не удалось собрать данные из MCP-источников подписки.");
        }

        DigestMcpTools mcpTools = new DigestMcpTools(activeServers, client, json, zone);
        List<ToolCallback> extraTools = List.of(MethodToolCallbackProvider.builder()
                .toolObjects(mcpTools)
                .build()
                .getToolCallbacks());
        List<String> activeSourceNames = activeServers.stream()
                .map(DigestMcpTools::formatSourceLabel)
                .toList();

        String content = harness.generateDigest(new DigestGenerationRequest(
                userId, zone, schedule.getId(), schedule.getTitle(), schedule.getPromptTemplate(),
                from, to, periodHours, json.writeValueAsString(fetched.updates()), activeSourceNames, extraTools
        ));
        var unavailable = new ArrayList<String>(excludedUnavailable);
        for (McpServer failedServer : fetched.unavailableServers()) {
            if (!mcpTools.coversPeriod(failedServer, from, to)) {
                unavailable.add(failedServer.getName());
            }
        }
        return unavailable.isEmpty() ? content
                : content + "\n\nНе удалось опросить источники: " + String.join(", ", unavailable);
    }

    private ZoneId resolveZoneId(String timezone) {
        if (timezone != null && !timezone.isBlank()) {
            try {
                return ZoneId.of(timezone);
            } catch (DateTimeException ignored) {
                return DEFAULT_TIMEZONE;
            }
        }
        return DEFAULT_TIMEZONE;
    }
}
