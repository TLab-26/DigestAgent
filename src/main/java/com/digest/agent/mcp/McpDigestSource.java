package com.digest.agent.mcp;

import com.digest.agent.domain.entity.McpServer;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class McpDigestSource {

    private static final TypeReference<Map<String, Object>> ARGUMENTS = new TypeReference<>() {};
    private final JsonMapper jsonMapper;

    public Connection connect(McpServer source) {
        URI uri = URI.create(source.getUrl());
        if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("Неверный URL MCP-источника");
        }
        String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            path += "?" + uri.getRawQuery();
        }
        var request = HttpRequest.newBuilder();
        if (source.getApiKey() != null && !source.getApiKey().isBlank()) {
            request.header("Authorization", "Bearer " + source.getApiKey());
        }
        var transport = HttpClientStreamableHttpTransport.builder(uri.getScheme() + "://" + uri.getRawAuthority())
                .endpoint(path)
                .requestBuilder(request)
                .connectTimeout(Duration.ofSeconds(3))
                .openConnectionOnStartup(false)
                .build();
        McpSyncClient client = McpClient.sync(transport)
                .initializationTimeout(Duration.ofSeconds(8))
                .requestTimeout(Duration.ofSeconds(10))
                .build();
        try {
            client.initialize();
            return new Connection(source, client);
        } catch (RuntimeException exception) {
            client.close();
            throw exception;
        }
    }

    public final class Connection implements AutoCloseable {

        private final McpServer source;
        private final McpSyncClient client;
        private boolean read;
        private boolean failed;

        private Connection(McpServer source, McpSyncClient client) {
            this.source = source;
            this.client = client;
        }

        public List<ToolCallback> tools() {
            var tools = new ArrayList<ToolCallback>();
            var cursors = new HashSet<String>();
            var page = client.listTools();
            while (true) {
                for (var tool : page.tools()) {
                    if (isReadOnly(tool)) {
                        tools.add(callback(tool, tools.size()));
                    }
                }
                String cursor = page.nextCursor();
                if (cursor == null || cursor.isBlank()) {
                    return tools;
                }
                if (!cursors.add(cursor)) {
                    throw new IllegalStateException("MCP-источник повторил курсор списка инструментов");
                }
                page = client.listTools(cursor);
            }
        }

        private boolean isReadOnly(McpSchema.Tool tool) {
            var annotations = tool.annotations();
            if (annotations != null && (Boolean.TRUE.equals(annotations.destructiveHint())
                    || Boolean.FALSE.equals(annotations.readOnlyHint()))) {
                return false;
            }
            return annotations != null && Boolean.TRUE.equals(annotations.readOnlyHint())
                    || tool.name().matches("(get|list|search|read|fetch|find|lookup|query)([-_].*|[A-Z].*|$)");
        }

        private ToolCallback callback(McpSchema.Tool tool, int index) {
            String name = "mcp_" + source.getId() + "_" + index;
            var definition = ToolDefinition.builder()
                    .name(name)
                    .description(source.getName() + " / " + tool.name()
                            + (tool.description() == null ? "" : ": " + tool.description()))
                    .inputSchema(jsonMapper.writeValueAsString(tool.inputSchema()))
                    .build();
            return new ToolCallback() {
                @Override
                public ToolDefinition getToolDefinition() {
                    return definition;
                }

                @Override
                public String call(String toolInput) {
                    try {
                        var arguments = jsonMapper.readValue(toolInput, ARGUMENTS);
                        var result = client.callTool(McpSchema.CallToolRequest.builder(tool.name())
                                .arguments(arguments)
                                .build());
                        if (!Boolean.TRUE.equals(result.isError())) {
                            String content = jsonMapper.writeValueAsString(
                                    result.structuredContent() == null ? result.content() : result.structuredContent());
                            read = true;
                            return content;
                        }
                    } catch (RuntimeException exception) {
                        failed = true;
                        return "Не удалось получить данные из MCP-источника.";
                    }
                    failed = true;
                    return "MCP-источник не смог выполнить запрос.";
                }
            };
        }

        public boolean wasRead() {
            return read;
        }

        public boolean hasFailed() {
            return failed;
        }

        public String name() {
            return source.getName();
        }

        @Override
        public void close() {
            client.close();
        }
    }
}
