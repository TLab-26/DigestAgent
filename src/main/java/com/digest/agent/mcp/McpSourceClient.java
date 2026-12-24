package com.digest.agent.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class McpSourceClient {
    private static final String BEARER_PREFIX = "Bearer";
    private static final int MAX_API_KEY_LENGTH = 512;

    public static String normalizeApiKey(String rawApiKey) {
        if (rawApiKey == null) {
            return null;
        }
        String value = rawApiKey.strip();
        if (value.isEmpty()) {
            return null;
        }
        if (value.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            if (value.length() == BEARER_PREFIX.length()) {
                throw new IllegalArgumentException("Токен доступа не может быть пустым.");
            }
            if (Character.isWhitespace(value.charAt(BEARER_PREFIX.length()))) {
                value = value.substring(BEARER_PREFIX.length()).strip();
                if (value.isEmpty()) {
                    throw new IllegalArgumentException("Токен доступа не может быть пустым.");
                }
            }
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Токен доступа содержит недопустимые символы.");
        }
        if (value.length() > MAX_API_KEY_LENGTH) {
            throw new IllegalArgumentException("Токен доступа должен содержать не более 512 символов.");
        }
        return value;
    }

    public List<Tool> listTools(URI endpoint) {
        return listTools(endpoint, null);
    }

    public List<Tool> listTools(URI endpoint, String apiKey) {
        try (var client = createClient(endpoint, apiKey)) {
            client.initialize();
            List<Tool> tools = new ArrayList<>();
            String cursor = null;
            do {
                var page = client.listTools(cursor);
                tools.addAll(page.tools());
                cursor = page.nextCursor();
            } while (cursor != null);
            return List.copyOf(tools);
        }
    }

    public CallToolResult callTool(URI endpoint, String name, Map<String, Object> arguments) {
        return callTool(endpoint, null, name, arguments);
    }

    public CallToolResult callTool(URI endpoint, String apiKey, String name, Map<String, Object> arguments) {
        try (var client = createClient(endpoint, apiKey)) {
            client.initialize();
            return client.callTool(CallToolRequest.builder(name).arguments(arguments).build());
        }
    }

    private McpSyncClient createClient(URI endpoint, String apiKey) {
        String token = normalizeApiKey(apiKey);
        String scheme = endpoint.getScheme();
        boolean httpEndpoint = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        if (!httpEndpoint
                || endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("Expected an HTTP(S) MCP endpoint");
        }
        String path = endpoint.getRawPath().isEmpty() ? "/" : endpoint.getRawPath();
        if (endpoint.getRawQuery() != null) {
            path += "?" + endpoint.getRawQuery();
        }
        var transportBuilder = HttpClientStreamableHttpTransport
                .builder(scheme + "://" + endpoint.getRawAuthority())
                .endpoint(path);
        if (token != null) {
            transportBuilder.httpRequestCustomizer((requestBuilder, method, uri, body, context) ->
                    requestBuilder.setHeader("Authorization", "Bearer " + token));
        }
        return McpClient.sync(transportBuilder.build())
                .requestTimeout(Duration.ofSeconds(10))
                .build();
    }
}
