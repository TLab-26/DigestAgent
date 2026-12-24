package com.digest.agent.mcp;

import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpSourceClientTests {
    @Test
    void listsAndCallsToolsOverStreamableHttp() throws Exception {
        try (var server = new MockMcpServer(0)) {
            var client = new McpSourceClient();
            assertThat(client.listTools(server.endpoint()))
                    .extracting(Tool::name)
                    .containsExactly("list_updates");

            var result = client.callTool(server.endpoint(), "list_updates", Map.of());
            assertThat(result.isError()).isNotEqualTo(true);
            assertThat(result.content()).singleElement()
                    .isInstanceOfSatisfying(TextContent.class, content ->
                            assertThat(content.text()).contains("DEMO-1"));
        }
    }

    @Test
    void readsChangedIssueStatusFromTheSameEndpoint() throws Exception {
        try (var server = new MockMcpServer(0); var http = HttpClient.newHttpClient()) {
            var client = new McpSourceClient();
            assertThat(client.callTool(server.endpoint(), "list_updates", Map.of()).content()).singleElement()
                    .isInstanceOfSatisfying(TextContent.class, text ->
                            assertThat(text.text()).contains("DEMO-1", "Open"));

            var request = HttpRequest.newBuilder(server.endpoint().resolve("/demo/status"))
                    .POST(HttpRequest.BodyPublishers.ofString("Done")).build();
            assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(204);

            assertThat(client.callTool(server.endpoint(), "list_updates", Map.of()).content()).singleElement()
                    .isInstanceOfSatisfying(TextContent.class, text ->
                            assertThat(text.text()).contains("DEMO-1", "с Open на Done"));
        }
    }

    @Test
    void listsAndCallsToolsWithBearerToken() throws Exception {
        try (var server = new MockMcpServer(0, "mcp_m2m_secret_123")) {
            var client = new McpSourceClient();
            assertThat(client.listTools(server.endpoint(), "mcp_m2m_secret_123"))
                    .extracting(Tool::name)
                    .containsExactly("list_updates");

            var result = client.callTool(server.endpoint(), "mcp_m2m_secret_123", "list_updates", Map.of());
            assertThat(result.isError()).isNotEqualTo(true);
            assertThat(result.content()).singleElement()
                    .isInstanceOfSatisfying(TextContent.class, content ->
                            assertThat(content.text()).contains("DEMO-1"));
        }
    }

    @Test
    void normalizesBearerPrefixAndWhitespace() throws Exception {
        assertThat(McpSourceClient.normalizeApiKey(null)).isNull();
        assertThat(McpSourceClient.normalizeApiKey("   ")).isNull();
        assertThat(McpSourceClient.normalizeApiKey("Bearer123")).isEqualTo("Bearer123");

        try (var server = new MockMcpServer(0, "mcp_m2m_secret_123")) {
            var client = new McpSourceClient();
            assertThat(client.listTools(server.endpoint(), "  bearer   mcp_m2m_secret_123  "))
                    .extracting(Tool::name)
                    .containsExactly("list_updates");
        }
    }

    @Test
    void failsWhenBearerTokenIsMissingOrWrong() throws Exception {
        try (var server = new MockMcpServer(0, "mcp_m2m_secret_123")) {
            var client = new McpSourceClient();
            assertThatThrownBy(() -> client.listTools(server.endpoint()))
                    .isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> client.listTools(server.endpoint(), "wrong"))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void rejectsInvalidApiKeyFormats() {
        assertThatThrownBy(() -> McpSourceClient.normalizeApiKey("Bearer"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> McpSourceClient.normalizeApiKey("Bearer   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> McpSourceClient.normalizeApiKey("tok\r\nX-Inject: 1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> McpSourceClient.normalizeApiKey("tok\nbar"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> McpSourceClient.normalizeApiKey("tok\0bar"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> McpSourceClient.normalizeApiKey("a".repeat(513)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sendsExactApplicationJsonContentTypeForStrictServers() throws Exception {
        ObjectMapper json = new ObjectMapper();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            try (exchange) {
                if (!"POST".equals(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(405, -1);
                    return;
                }
                if (!"Bearer strict-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                if (!"application/json".equals(contentType)) {
                    byte[] err = "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32700,\"message\":\"Unsupported Media Type\"}}"
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(400, err.length);
                    exchange.getResponseBody().write(err);
                    return;
                }
                var req = json.readTree(exchange.getRequestBody());
                if (req.get("id") == null) {
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(202, -1);
                    return;
                }
                String method = req.path("method").asString();
                Map<String, Object> result = switch (method) {
                    case "initialize" -> Map.of(
                            "protocolVersion", "2024-11-05",
                            "serverInfo", Map.of("name", "Demo MCP Server", "version", "1.0.0"),
                            "capabilities", Map.of("tools", Map.of("list", true, "call", true)));
                    case "tools/list" -> Map.of("tools", List.of(Map.of(
                            "name", "mockmcpStatus",
                            "description", "Get the server status",
                            "inputSchema", Map.of("type", "object", "properties", Map.of()))));
                    case "tools/call" -> Map.of("content", List.of(Map.of("type", "text", "text", "OK")));
                    default -> throw new IllegalStateException("Unexpected method: " + method);
                };
                byte[] body = json.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", req.get("id"), "result", result));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
            var client = new McpSourceClient();
            assertThat(client.listTools(endpoint, "Bearer strict-token"))
                    .extracting(Tool::name)
                    .containsExactly("mockmcpStatus");
            var result = client.callTool(endpoint, "strict-token", "mockmcpStatus", Map.of());
            assertThat(result.content()).singleElement()
                    .isInstanceOfSatisfying(TextContent.class, content ->
                            assertThat(content.text()).isEqualTo("OK"));
        } finally {
            server.stop(0);
        }
    }
}
