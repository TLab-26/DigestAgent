package com.digest.agent.mcp;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.repository.McpServerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class McpRegistrationService {
    private final McpSourceClient client;
    private final McpServerRepository repository;
    private final ObjectMapper json;

    public McpServer register(Long userId, String name, String url) {
        String sourceName = name.strip();
        String sourceUrl = url.strip();
        if (sourceName.isEmpty() || sourceName.length() > 100) {
            throw new IllegalArgumentException("Имя источника должно содержать от 1 до 100 символов.");
        }
        if (sourceUrl.isEmpty() || sourceUrl.length() > 2048) {
            throw new IllegalArgumentException("URL источника должен содержать от 1 до 2048 символов.");
        }
        URI endpoint = URI.create(sourceUrl);
        return repository.findByUserIdAndUrl(userId, sourceUrl)
                .orElseGet(() -> discoverAndSave(userId, sourceName, sourceUrl, endpoint));
    }

    private McpServer discoverAndSave(Long userId, String name, String url, URI endpoint) {
        var tools = client.listTools(endpoint);
        String schema = json.writeValueAsString(Map.of("tools", tools));
        repository.insertIfAbsent(userId, name, url, schema);
        return repository.findByUserIdAndUrl(userId, url).orElseThrow();
    }
}
