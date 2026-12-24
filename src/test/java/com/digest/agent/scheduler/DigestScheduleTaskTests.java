package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.mcp.McpSourceClient;
import com.digest.agent.service.DigestService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DigestScheduleTaskTests {
    private final AgentHarnessService harness = mock(AgentHarnessService.class);
    private final DigestService digestService = mock(DigestService.class);
    private final McpSourceClient client = mock(McpSourceClient.class);
    private final ObjectMapper json = new ObjectMapper();
    private final DigestScheduleTask task = new DigestScheduleTask(harness, digestService, client, json);

    @Test
    void passesStoredApiKeyToMcpSourceClient() {
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        McpServer server = McpServer.builder()
                .id(10L)
                .user(user)
                .name("Protected")
                .url("https://mcp.example.com/mcp")
                .apiKey("mcp_secret_token")
                .status(McpStatus.ACTIVE)
                .build();
        Schedule schedule = Schedule.builder()
                .id(5L)
                .user(user)
                .title("Daily")
                .promptTemplate("Prompt")
                .mcpServers(Set.of(server))
                .build();
        CallToolResult result = CallToolResult.builder()
                .content(List.of(new TextContent("Update 1")))
                .build();
        when(client.callTool(eq(URI.create("https://mcp.example.com/mcp")), eq("mcp_secret_token"), eq("list_updates"), anyMap()))
                .thenReturn(result);
        when(harness.generateDigest(eq("Prompt"), anyString())).thenReturn("Digest body");

        task.execute(schedule);

        var sourceData = ArgumentCaptor.forClass(String.class);
        verify(harness).generateDigest(eq("Prompt"), sourceData.capture());
        assertThat(sourceData.getValue()).contains("Update 1").doesNotContain("mcp_secret_token");
        verify(client).callTool(eq(URI.create("https://mcp.example.com/mcp")), eq("mcp_secret_token"), eq("list_updates"), anyMap());
        verify(digestService).save(user, schedule, "Daily", "Digest body");
    }

    @Test
    void supportsSourcesWithoutApiKey() {
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        McpServer server = McpServer.builder()
                .id(11L)
                .user(user)
                .name("Public")
                .url("https://public.example.com/mcp")
                .apiKey(null)
                .status(McpStatus.ACTIVE)
                .build();
        Schedule schedule = Schedule.builder()
                .id(6L)
                .user(user)
                .title("Public Digest")
                .promptTemplate("Prompt")
                .mcpServers(Set.of(server))
                .build();
        CallToolResult result = CallToolResult.builder()
                .content(List.of(new TextContent("Public update")))
                .build();
        when(client.callTool(eq(URI.create("https://public.example.com/mcp")), isNull(), eq("list_updates"), anyMap()))
                .thenReturn(result);
        when(harness.generateDigest(eq("Prompt"), anyString())).thenReturn("Public digest body");

        task.execute(schedule);

        verify(client).callTool(eq(URI.create("https://public.example.com/mcp")), isNull(), eq("list_updates"), anyMap());
        verify(digestService).save(user, schedule, "Public Digest", "Public digest body");
    }

    @Test
    void marksSourceUnavailableWhenAuthenticatedCallFails() {
        User user = User.builder().id(1L).username("dev").timezone("Europe/Moscow").build();
        McpServer failing = McpServer.builder()
                .id(10L)
                .user(user)
                .name("Protected")
                .url("https://protected.example.com/mcp")
                .apiKey("mcp_secret_token")
                .status(McpStatus.ACTIVE)
                .build();
        McpServer working = McpServer.builder()
                .id(11L)
                .user(user)
                .name("Working")
                .url("https://working.example.com/mcp")
                .status(McpStatus.ACTIVE)
                .build();
        Schedule schedule = Schedule.builder()
                .id(7L)
                .user(user)
                .title("Mixed")
                .promptTemplate("Prompt")
                .mcpServers(Set.of(failing, working))
                .build();
        when(client.callTool(eq(URI.create("https://protected.example.com/mcp")), eq("mcp_secret_token"), eq("list_updates"), anyMap()))
                .thenThrow(new RuntimeException("401 Unauthorized"));
        when(client.callTool(eq(URI.create("https://working.example.com/mcp")), isNull(), eq("list_updates"), anyMap()))
                .thenReturn(CallToolResult.builder().content(List.of(new TextContent("Working update"))).build());
        when(harness.generateDigest(eq("Prompt"), anyString())).thenReturn("Partial digest");

        task.execute(schedule);

        var content = ArgumentCaptor.forClass(String.class);
        verify(digestService).save(eq(user), eq(schedule), eq("Mixed"), content.capture());
        assertThat(content.getValue())
                .contains("Partial digest")
                .contains("Не удалось опросить источники: Protected")
                .doesNotContain("mcp_secret_token");
    }
}
