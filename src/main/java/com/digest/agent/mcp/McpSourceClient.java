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
    public List<Tool> listTools(URI endpoint) {
        try (var client = createClient(endpoint)) {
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
        try (var client = createClient(endpoint)) {
            client.initialize();
            return client.callTool(CallToolRequest.builder(name).arguments(arguments).build());
        }
    }

    private McpSyncClient createClient(URI endpoint) {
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
        var transport = HttpClientStreamableHttpTransport
                .builder(scheme + "://" + endpoint.getRawAuthority())
                .endpoint(path)
                .build();
        return McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(10))
                .build();
    }
}
