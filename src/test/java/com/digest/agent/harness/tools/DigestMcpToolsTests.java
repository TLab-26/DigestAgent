package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.mcp.McpSourceClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class DigestMcpToolsTests {

    private final McpSourceClient client = mock(McpSourceClient.class);
    private final ObjectMapper json = JsonMapper.builder().build();
    private final ZoneId samara = ZoneId.of("Europe/Samara");

    private McpServer server(Long id, String name, String url) {
        return McpServer.builder()
                .id(id)
                .name(name)
                .url(url)
                .status(McpStatus.ACTIVE)
                .build();
    }

    @Test
    void listUpdatesQueriesAllActiveServersWhenSourceOmitted() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        McpServer news = server(2L, "News", "http://127.0.0.1:8091/mcp/news");
        when(client.callTool(eq(URI.create(jira.getUrl())), eq("list_updates"),
                eq(Map.of("from", "2026-12-01T00:00:00Z", "to", "2026-12-08T00:00:00Z"))))
                .thenReturn(new CallToolResult(List.of(new TextContent("jira-update")), false, null, null));
        when(client.callTool(eq(URI.create(news.getUrl())), eq("list_updates"),
                eq(Map.of("from", "2026-12-01T00:00:00Z", "to", "2026-12-08T00:00:00Z"))))
                .thenReturn(new CallToolResult(List.of(new TextContent("news-update")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira, news), client, json, samara);
        JsonNode result = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-08T00:00:00Z", null));

        assertEquals("2026-12-01T00:00:00Z", result.path("from").asString());
        assertEquals("2026-12-08T00:00:00Z", result.path("to").asString());
        assertEquals(2, result.path("updates").size());
        assertEquals("Jira", result.path("updates").get(0).path("source").asString());
        assertEquals(1L, result.path("updates").get(0).path("sourceId").asLong());
        assertEquals("News", result.path("updates").get(1).path("source").asString());
        assertTrue(result.path("unavailable").isMissingNode());
    }

    @Test
    void listUpdatesFiltersBySourceNameCaseInsensitiveOrNumericId() {
        McpServer jira = server(10L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        McpServer news = server(20L, "News", "http://127.0.0.1:8091/mcp/news");
        when(client.callTool(eq(URI.create(news.getUrl())), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("news-only")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira, news), client, json, samara);

        JsonNode byName = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", "news"));
        assertEquals(1, byName.path("updates").size());
        assertEquals("News", byName.path("updates").get(0).path("source").asString());

        JsonNode byId = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", "20"));
        assertEquals(1, byId.path("updates").size());
        assertEquals(20L, byId.path("updates").get(0).path("sourceId").asLong());

        verify(client, never()).callTool(eq(URI.create(jira.getUrl())), anyString(), any());
    }

    @Test
    void listUpdatesNormalizesOffsetDateTimeLocalDateTimeAndLocalDate() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        when(client.callTool(eq(URI.create(jira.getUrl())), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("ok")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira), client, json, samara);

        JsonNode offsetResult = json.readTree(tools.listUpdates("2026-12-01T04:00:00+04:00", "2026-12-02T04:00:00+04:00", null));
        assertEquals("2026-12-01T00:00:00Z", offsetResult.path("from").asString());
        assertEquals("2026-12-02T00:00:00Z", offsetResult.path("to").asString());

        JsonNode localDateTimeResult = json.readTree(tools.listUpdates("2026-12-01T09:00:00", "2026-12-02T09:00:00", null));
        assertEquals("2026-12-01T05:00:00Z", localDateTimeResult.path("from").asString());
        assertEquals("2026-12-02T05:00:00Z", localDateTimeResult.path("to").asString());

        JsonNode localDateResult = json.readTree(tools.listUpdates("2026-12-01", "2026-12-02", null));
        assertEquals("2026-11-30T20:00:00Z", localDateResult.path("from").asString());
        assertEquals("2026-12-02T19:59:59.999999999Z", localDateResult.path("to").asString());
    }

    @Test
    void listUpdatesRejectsUnknownSourceWithoutCallingClient() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        DigestMcpTools tools = new DigestMcpTools(List.of(jira), client, json, samara);

        JsonNode result = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", "Other"));

        assertTrue(result.has("error"));
        assertTrue(result.path("error").asString().contains("Jira"));
        verifyNoInteractions(client);
    }

    @Test
    void listUpdatesRejectsInvalidOrReversedDatesWithoutCallingClient() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        DigestMcpTools tools = new DigestMcpTools(List.of(jira), client, json, samara);

        assertTrue(json.readTree(tools.listUpdates("", "2026-12-02T00:00:00Z", null)).has("error"));
        assertTrue(json.readTree(tools.listUpdates("not-a-date", "2026-12-02T00:00:00Z", null)).has("error"));
        assertTrue(json.readTree(tools.listUpdates("2026-12-05T00:00:00Z", "2026-12-02T00:00:00Z", null)).has("error"));
        verifyNoInteractions(client);
    }

    @Test
    void listUpdatesReportsFailedOrErroredSourcesInUnavailable() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        McpServer news = server(2L, "News", "http://127.0.0.1:8091/mcp/news");
        McpServer mail = server(3L, "Mail", "http://127.0.0.1:8091/mcp/mail");

        when(client.callTool(eq(URI.create(jira.getUrl())), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("ok")), false, null, null));
        when(client.callTool(eq(URI.create(news.getUrl())), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("bad")), true, null, null));
        when(client.callTool(eq(URI.create(mail.getUrl())), eq("list_updates"), any()))
                .thenThrow(new RuntimeException("timeout"));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira, news, mail), client, json, samara);
        JsonNode result = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", null));

        assertEquals(1, result.path("updates").size());
        assertEquals("Jira", result.path("updates").get(0).path("source").asString());
        assertEquals(2, result.path("unavailable").size());
        assertEquals("News", result.path("unavailable").get(0).asString());
        assertEquals("Mail", result.path("unavailable").get(1).asString());
    }
}
