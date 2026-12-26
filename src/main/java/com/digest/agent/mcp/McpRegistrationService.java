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
        return register(userId, name, url, null);
    }

    public McpServer register(Long userId, String name, String url, String apiKey) {
        if (name == null) {
            throw new IllegalArgumentException("Имя источника должно содержать от 1 до 100 символов.");
        }
        if (url == null) {
            throw new IllegalArgumentException("URL источника должен содержать от 1 до 2048 символов.");
        }
        String sourceName = name.strip();
        String sourceUrl = url.strip();
        if (sourceName.isEmpty() || sourceName.length() > 100) {
            throw new IllegalArgumentException("Имя источника должно содержать от 1 до 100 символов.");
        }
        if (sourceUrl.isEmpty() || sourceUrl.length() > 2048) {
            throw new IllegalArgumentException("URL источника должен содержать от 1 до 2048 символов.");
        }
        String normalizedApiKey = McpSourceClient.normalizeApiKey(apiKey);
        URI endpoint = URI.create(sourceUrl);
        return repository.findByUserIdAndUrl(userId, sourceUrl)
                .map(existing -> {
                    if (normalizedApiKey == null || normalizedApiKey.equals(existing.getApiKey())) {
                        return existing;
                    }
                    return rediscoverAndUpdate(userId, existing, endpoint, normalizedApiKey);
                })
                .orElseGet(() -> discoverAndSave(userId, sourceName, sourceUrl, endpoint, normalizedApiKey));
    }

    private McpServer discoverAndSave(Long userId, String name, String url, URI endpoint, String apiKey) {
        var tools = client.listTools(endpoint, apiKey);
        String schema = json.writeValueAsString(Map.of("tools", tools));
        repository.insertIfAbsent(userId, name, url, apiKey, schema);
        return repository.findByUserIdAndUrl(userId, url).orElseThrow();
    }

    private McpServer rediscoverAndUpdate(Long userId, McpServer existing, URI endpoint, String apiKey) {
        var tools = client.listTools(endpoint, apiKey);
        String schema = json.writeValueAsString(Map.of("tools", tools));
        repository.updateAuthAndSchema(existing.getId(), userId, apiKey, schema);
        return repository.findByUserIdAndUrl(userId, existing.getUrl()).orElseThrow();
    }
}
