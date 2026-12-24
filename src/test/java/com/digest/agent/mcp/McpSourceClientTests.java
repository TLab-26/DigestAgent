package com.digest.agent.mcp;

import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
}
