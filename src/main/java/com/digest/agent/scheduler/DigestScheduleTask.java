package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.domain.exception.DigestSaveException;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.mcp.McpSourceClient;
import com.digest.agent.service.DigestService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class DigestScheduleTask implements ScheduleTask {
    private final AgentHarnessService harness;
    private final DigestService digestService;
    private final McpSourceClient client;
    private final ObjectMapper json;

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
        if (schedule.getMcpServers().isEmpty()) {
            return harness.generateDigest(schedule.getPromptTemplate());
        }

        Instant to = Instant.now();
        var arguments = Map.<String, Object>of("from", to.minus(1, ChronoUnit.DAYS).toString(), "to", to.toString());
        var updates = new ArrayList<Map<String, Object>>();
        var unavailable = new ArrayList<String>();
        for (var server : schedule.getMcpServers()) {
            if (server.getStatus() != McpStatus.ACTIVE
                    || !schedule.getUser().getId().equals(server.getUser().getId())) {
                unavailable.add(server.getName());
                continue;
            }
            try {
                var result = client.callTool(URI.create(server.getUrl()), server.getApiKey(), "list_updates", arguments);
                if (Boolean.TRUE.equals(result.isError())) {
                    unavailable.add(server.getName());
                    continue;
                }
                var source = new LinkedHashMap<String, Object>();
                source.put("source", server.getName());
                source.put("content", result.content());
                source.put("structuredContent", result.structuredContent());
                updates.add(source);
            } catch (RuntimeException exception) {
                log.warn("Could not read MCP source {} for schedule {}", server.getId(), schedule.getId());
                unavailable.add(server.getName());
            }
        }
        if (updates.isEmpty()) {
            throw new IllegalStateException("Не удалось собрать данные из MCP-источников подписки.");
        }
        String content = harness.generateDigest(schedule.getPromptTemplate(), json.writeValueAsString(updates));
        return unavailable.isEmpty() ? content
                : content + "\n\nНе удалось опросить источники: " + String.join(", ", unavailable);
    }
}
