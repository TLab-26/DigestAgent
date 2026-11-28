package com.digest.agent.mcp;

import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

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
}
