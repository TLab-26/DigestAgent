package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.mcp.McpSourceClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class DigestMcpToolsTests {

    private final McpSourceClient client = mock(McpSourceClient.class);
    private final ObjectMapper json = JsonMapper.builder().build();
    private final ZoneId samara = ZoneId.of("Europe/Samara");

    private McpServer server(Long id, String name, String url) {
        return server(id, name, url, null);
    }

    private McpServer server(Long id, String name, String url, String apiKey) {
        return McpServer.builder()
                .id(id)
                .name(name)
                .url(url)
                .apiKey(apiKey)
                .status(McpStatus.ACTIVE)
                .build();
    }

    @Test
    void listUpdatesQueriesAllActiveServersWhenSourceOmitted() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        McpServer news = server(2L, "News", "http://127.0.0.1:8091/mcp/news");
        when(client.callTool(eq(URI.create(jira.getUrl())), isNull(), eq("list_updates"),
                eq(Map.of("from", "2026-12-01T00:00:00Z", "to", "2026-12-08T00:00:00Z"))))
                .thenReturn(new CallToolResult(List.of(new TextContent("jira-update")), false, null, null));
        when(client.callTool(eq(URI.create(news.getUrl())), isNull(), eq("list_updates"),
                eq(Map.of("from", "2026-12-01T00:00:00Z", "to", "2026-12-08T00:00:00Z"))))
                .thenReturn(new CallToolResult(List.of(new TextContent("news-update")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira, news), client, json, samara);
        JsonNode result = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-08T00:00:00Z", null, null));

        assertEquals("2026-12-01T00:00:00Z", result.path("from").asString());
        assertEquals("2026-12-08T00:00:00Z", result.path("to").asString());
        assertEquals(2, result.path("updates").size());
        assertEquals("Jira", result.path("updates").get(0).path("source").asString());
        assertEquals(1L, result.path("updates").get(0).path("sourceId").asLong());
        assertEquals("News", result.path("updates").get(1).path("source").asString());
        assertTrue(result.path("unavailable").isMissingNode());
    }

    @Test
    void listUpdatesFiltersBySourceNameCaseInsensitiveOrNumericSourceId() {
        McpServer jira = server(10L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        McpServer news = server(20L, "News", "http://127.0.0.1:8091/mcp/news");
        when(client.callTool(eq(URI.create(news.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("news-only")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira, news), client, json, samara);

        JsonNode byName = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", null, "news"));
        assertEquals(1, byName.path("updates").size());
        assertEquals("News", byName.path("updates").get(0).path("source").asString());

        JsonNode byId = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", 20L, null));
        assertEquals(1, byId.path("updates").size());
        assertEquals(20L, byId.path("updates").get(0).path("sourceId").asLong());

        verify(client, never()).callTool(eq(URI.create(jira.getUrl())), any(), anyString(), any());
    }

    @Test
    void listUpdatesDistinguishesNumericNameFromMatchingId() {
        McpServer jira = server(2L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        McpServer numericName = server(5L, "2", "http://127.0.0.1:8091/mcp/numeric");
        when(client.callTool(eq(URI.create(jira.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("jira-data")), false, null, null));
        when(client.callTool(eq(URI.create(numericName.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("numeric-data")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira, numericName), client, json, samara);

        JsonNode byId = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", 2L, null));
        assertEquals(1, byId.path("updates").size());
        assertEquals(2L, byId.path("updates").get(0).path("sourceId").asLong());
        assertEquals("Jira", byId.path("updates").get(0).path("source").asString());

        JsonNode byName = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", null, "2"));
        assertEquals(1, byName.path("updates").size());
        assertEquals(5L, byName.path("updates").get(0).path("sourceId").asLong());
        assertEquals("2", byName.path("updates").get(0).path("source").asString());
    }

    @Test
    void listUpdatesRejectsAmbiguousDuplicateNamesAndConflictingParameters() {
        McpServer gitlabA = server(1L, "GitLab", "http://127.0.0.1:8091/mcp/gitlab-a");
        McpServer gitlabB = server(2L, "GitLab", "http://127.0.0.1:8091/mcp/gitlab-b");
        when(client.callTool(eq(URI.create(gitlabB.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("gitlab-b")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(gitlabA, gitlabB), client, json, samara);

        JsonNode ambiguous = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", null, "GitLab"));
        assertTrue(ambiguous.has("error"));
        assertTrue(ambiguous.path("error").asString().contains("id=1"));
        assertTrue(ambiguous.path("error").asString().contains("id=2"));

        JsonNode conflict = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", 2L, "Jira"));
        assertTrue(conflict.has("error"));
        assertTrue(conflict.path("error").asString().contains("GitLab"));

        verifyNoInteractions(client);

        JsonNode exact = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", 2L, "GitLab"));
        assertEquals(1, exact.path("updates").size());
        assertEquals(2L, exact.path("updates").get(0).path("sourceId").asLong());
        verify(client, never()).callTool(eq(URI.create(gitlabA.getUrl())), any(), anyString(), any());
    }

    @Test
    void listUpdatesDoesNotMatchIdViaSourceNameParameter() {
        McpServer news = server(20L, "News", "http://127.0.0.1:8091/mcp/news");
        DigestMcpTools tools = new DigestMcpTools(List.of(news), client, json, samara);

        JsonNode result = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", null, "20"));
        assertTrue(result.has("error"));
        assertTrue(result.path("error").asString().contains("sourceId"));
        verifyNoInteractions(client);
    }

    @Test
    void listUpdatesWorksThroughSpringAiToolCallbackWithOptionalParameters() {
        McpServer jira = server(2L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        McpServer news = server(5L, "News", "http://127.0.0.1:8091/mcp/news");
        when(client.callTool(any(URI.class), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("ok")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira, news), client, json, samara);
        ToolCallback callback = MethodToolCallbackProvider.builder()
                .toolObjects(tools)
                .build()
                .getToolCallbacks()[0];

        JsonNode all = json.readTree(callback.call(
                "{\"from\":\"2026-12-01T00:00:00Z\",\"to\":\"2026-12-02T00:00:00Z\"}"));
        assertEquals(2, all.path("updates").size());

        JsonNode byId = json.readTree(callback.call(
                "{\"from\":\"2026-12-01T00:00:00Z\",\"to\":\"2026-12-02T00:00:00Z\",\"sourceId\":2}"));
        assertEquals(1, byId.path("updates").size());
        assertEquals(2L, byId.path("updates").get(0).path("sourceId").asLong());

        JsonNode byName = json.readTree(callback.call(
                "{\"from\":\"2026-12-01T00:00:00Z\",\"to\":\"2026-12-02T00:00:00Z\",\"source\":\"News\"}"));
        assertEquals(1, byName.path("updates").size());
        assertEquals(5L, byName.path("updates").get(0).path("sourceId").asLong());
    }

    @Test
    void coversPeriodTracksMergedIntervalsPerServerInstance() {
        McpServer gitlabA = server(1L, "GitLab", "http://127.0.0.1:8091/mcp/gitlab-a");
        McpServer gitlabB = server(2L, "GitLab", "http://127.0.0.1:8091/mcp/gitlab-b");
        when(client.callTool(eq(URI.create(gitlabA.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("ok")), false, null, null));
        when(client.callTool(eq(URI.create(gitlabB.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("err")), true, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(gitlabA, gitlabB), client, json, samara);
        Instant start = Instant.parse("2026-12-01T00:00:00Z");
        Instant mid1 = Instant.parse("2026-12-04T00:00:00Z");
        Instant mid2 = Instant.parse("2026-12-05T00:00:00Z");
        Instant end = Instant.parse("2026-12-08T00:00:00Z");

        assertFalse(tools.coversPeriod(gitlabA, start, end));

        tools.listUpdates(start.toString(), mid1.toString(), 1L, null);
        tools.listUpdates(mid2.toString(), end.toString(), 1L, null);
        assertFalse(tools.coversPeriod(gitlabA, start, end));

        tools.listUpdates(mid1.toString(), mid2.toString(), 1L, null);
        assertTrue(tools.coversPeriod(gitlabA, start, end));
        assertFalse(tools.coversPeriod(gitlabB, start, end));

        tools.listUpdates(start.toString(), end.toString(), 2L, null);
        assertFalse(tools.coversPeriod(gitlabB, start, end));
    }

    @Test
    void listUpdatesNormalizesOffsetDateTimeLocalDateTimeAndLocalDate() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        when(client.callTool(eq(URI.create(jira.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("ok")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira), client, json, samara);

        JsonNode offsetResult = json.readTree(tools.listUpdates("2026-12-01T04:00:00+04:00", "2026-12-02T04:00:00+04:00", null, null));
        assertEquals("2026-12-01T00:00:00Z", offsetResult.path("from").asString());
        assertEquals("2026-12-02T00:00:00Z", offsetResult.path("to").asString());

        JsonNode localDateTimeResult = json.readTree(tools.listUpdates("2026-12-01T09:00:00", "2026-12-02T09:00:00", null, null));
        assertEquals("2026-12-01T05:00:00Z", localDateTimeResult.path("from").asString());
        assertEquals("2026-12-02T05:00:00Z", localDateTimeResult.path("to").asString());

        JsonNode localDateResult = json.readTree(tools.listUpdates("2026-12-01", "2026-12-02", null, null));
        assertEquals("2026-11-30T20:00:00Z", localDateResult.path("from").asString());
        assertEquals("2026-12-02T19:59:59.999999999Z", localDateResult.path("to").asString());
    }

    @Test
    void listUpdatesPassesBearerTokenWithoutLeakingItInResponse() {
        McpServer protectedServer = server(7L, "Protected", "http://127.0.0.1:8091/mcp/protected", "secret-token");
        when(client.callTool(eq(URI.create(protectedServer.getUrl())), eq("secret-token"), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("protected-update")), false, null, null));

        DigestMcpTools tools = new DigestMcpTools(List.of(protectedServer), client, json, samara);
        String raw = tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", 7L, null);
        assertFalse(raw.contains("secret-token"));
        JsonNode result = json.readTree(raw);
        assertEquals(1, result.path("updates").size());
        assertEquals("Protected", result.path("updates").get(0).path("source").asString());
        verify(client).callTool(eq(URI.create(protectedServer.getUrl())), eq("secret-token"), eq("list_updates"), any());
    }

    @Test
    void listUpdatesRejectsUnknownSourceWithoutCallingClient() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        DigestMcpTools tools = new DigestMcpTools(List.of(jira), client, json, samara);

        JsonNode result = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", null, "Other"));

        assertTrue(result.has("error"));
        assertTrue(result.path("error").asString().contains("Jira"));
        verifyNoInteractions(client);
    }

    @Test
    void listUpdatesRejectsInvalidOrReversedDatesWithoutCallingClient() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        DigestMcpTools tools = new DigestMcpTools(List.of(jira), client, json, samara);

        assertTrue(json.readTree(tools.listUpdates("", "2026-12-02T00:00:00Z", null, null)).has("error"));
        assertTrue(json.readTree(tools.listUpdates("not-a-date", "2026-12-02T00:00:00Z", null, null)).has("error"));
        assertTrue(json.readTree(tools.listUpdates("2026-12-05T00:00:00Z", "2026-12-02T00:00:00Z", null, null)).has("error"));
        verifyNoInteractions(client);
    }

    @Test
    void listUpdatesReportsFailedOrErroredSourcesInUnavailable() {
        McpServer jira = server(1L, "Jira", "http://127.0.0.1:8091/mcp/jira");
        McpServer news = server(2L, "News", "http://127.0.0.1:8091/mcp/news");
        McpServer mail = server(3L, "Mail", "http://127.0.0.1:8091/mcp/mail");

        when(client.callTool(eq(URI.create(jira.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("ok")), false, null, null));
        when(client.callTool(eq(URI.create(news.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("bad")), true, null, null));
        when(client.callTool(eq(URI.create(mail.getUrl())), isNull(), eq("list_updates"), any()))
                .thenThrow(new RuntimeException("timeout"));

        DigestMcpTools tools = new DigestMcpTools(List.of(jira, news, mail), client, json, samara);
        JsonNode result = json.readTree(tools.listUpdates("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", null, null));

        assertEquals(1, result.path("updates").size());
        assertEquals("Jira", result.path("updates").get(0).path("source").asString());
        assertEquals(2, result.path("unavailable").size());
        assertEquals("News", result.path("unavailable").get(0).asString());
        assertEquals("Mail", result.path("unavailable").get(1).asString());
    }
}
