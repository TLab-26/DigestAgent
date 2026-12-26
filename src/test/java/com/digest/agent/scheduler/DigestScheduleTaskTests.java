package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.harness.DigestGenerationRequest;
import com.digest.agent.mcp.McpSourceClient;
import com.digest.agent.service.DigestService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class DigestScheduleTaskTests {

    private final AgentHarnessService harness = mock(AgentHarnessService.class);
    private final DigestService digestService = mock(DigestService.class);
    private final McpSourceClient client = mock(McpSourceClient.class);
    private final ObjectMapper json = JsonMapper.builder().build();
    private final Instant fixedNow = Instant.parse("2026-12-10T06:00:00Z");
    private final DigestScheduleTask task = new DigestScheduleTask(
            harness, digestService, client, json, Clock.fixed(fixedNow, ZoneOffset.UTC));

    private User user(Long id, String timezone) {
        return User.builder().id(id).username("user-" + id).timezone(timezone).build();
    }

    private McpServer server(Long id, User owner, String name, String url, McpStatus status) {
        return server(id, owner, name, url, null, status);
    }

    private McpServer server(Long id, User owner, String name, String url, String apiKey, McpStatus status) {
        return McpServer.builder().id(id).user(owner).name(name).url(url).apiKey(apiKey).status(status).build();
    }

    @Test
    void passesStoredApiKeyToMcpSourceClient() {
        User owner = user(1L, "Europe/Moscow");
        McpServer protectedServer = server(10L, owner, "Protected",
                "https://mcp.example.com/mcp", "mcp_secret_token", McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(5L)
                .user(owner)
                .title("Daily")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Prompt")
                .mcpServers(Set.of(protectedServer))
                .build();
        CallToolResult result = CallToolResult.builder()
                .content(List.of(new TextContent("Update 1")))
                .build();
        when(client.callTool(eq(URI.create("https://mcp.example.com/mcp")), eq("mcp_secret_token"), eq("list_updates"), anyMap()))
                .thenReturn(result);
        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenReturn("Digest body");

        task.execute(schedule);

        ArgumentCaptor<DigestGenerationRequest> captor = ArgumentCaptor.forClass(DigestGenerationRequest.class);
        verify(harness).generateDigest(captor.capture());
        assertTrue(captor.getValue().sourceData().contains("Update 1"));
        assertFalse(captor.getValue().sourceData().contains("mcp_secret_token"));
        verify(client).callTool(eq(URI.create("https://mcp.example.com/mcp")), eq("mcp_secret_token"), eq("list_updates"), anyMap());
        verify(digestService).save(owner, schedule, "Daily", "Digest body");
    }

    @Test
    void supportsSourcesWithoutApiKey() {
        User owner = user(1L, "Europe/Moscow");
        McpServer publicServer = server(11L, owner, "Public",
                "https://public.example.com/mcp", null, McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(6L)
                .user(owner)
                .title("Public Digest")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Prompt")
                .mcpServers(Set.of(publicServer))
                .build();
        CallToolResult result = CallToolResult.builder()
                .content(List.of(new TextContent("Public update")))
                .build();
        when(client.callTool(eq(URI.create("https://public.example.com/mcp")), isNull(), eq("list_updates"), anyMap()))
                .thenReturn(result);
        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenReturn("Public digest body");

        task.execute(schedule);

        verify(client).callTool(eq(URI.create("https://public.example.com/mcp")), isNull(), eq("list_updates"), anyMap());
        verify(digestService).save(owner, schedule, "Public Digest", "Public digest body");
    }

    @Test
    void marksSourceUnavailableWhenAuthenticatedCallFails() {
        User owner = user(1L, "Europe/Moscow");
        McpServer failing = server(10L, owner, "Protected",
                "https://protected.example.com/mcp", "mcp_secret_token", McpStatus.ACTIVE);
        McpServer working = server(11L, owner, "Working",
                "https://working.example.com/mcp", null, McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(7L)
                .user(owner)
                .title("Mixed")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Prompt")
                .mcpServers(Set.of(failing, working))
                .build();
        when(client.callTool(eq(URI.create("https://protected.example.com/mcp")), eq("mcp_secret_token"), eq("list_updates"), anyMap()))
                .thenThrow(new RuntimeException("401 Unauthorized"));
        when(client.callTool(eq(URI.create("https://working.example.com/mcp")), isNull(), eq("list_updates"), anyMap()))
                .thenReturn(CallToolResult.builder().content(List.of(new TextContent("Working update"))).build());
        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenReturn("Partial digest");

        task.execute(schedule);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(digestService).save(eq(owner), eq(schedule), eq("Mixed"), content.capture());
        assertTrue(content.getValue().contains("Partial digest"));
        assertTrue(content.getValue().contains("Не удалось опросить источники: Protected"));
        assertFalse(content.getValue().contains("mcp_secret_token"));
    }

    @Test
    void dailyScheduleWithSevenDayPeriodPrefetchesAllActiveSourcesFor168Hours() {
        User owner = user(1L, "Europe/Samara");
        McpServer jira = server(1L, owner, "Jira", "http://127.0.0.1:8091/mcp/jira", McpStatus.ACTIVE);
        McpServer news = server(2L, owner, "News", "http://127.0.0.1:8091/mcp/news", McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(10L)
                .user(owner)
                .title("Ежедневная сводка за неделю")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Собери сводку за неделю")
                .periodHours(168)
                .mcpServers(Set.of(news, jira))
                .build();

        Map<String, Object> expectedArgs = Map.of(
                "from", fixedNow.minus(Duration.ofDays(7)).toString(),
                "to", fixedNow.toString()
        );
        when(client.callTool(eq(URI.create(jira.getUrl())), isNull(), eq("list_updates"), eq(expectedArgs)))
                .thenReturn(new CallToolResult(List.of(new TextContent("jira-week")), false, null, null));
        when(client.callTool(eq(URI.create(news.getUrl())), isNull(), eq("list_updates"), eq(expectedArgs)))
                .thenReturn(new CallToolResult(List.of(new TextContent("news-week")), false, null, null));
        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenReturn("Готовая сводка");

        task.execute(schedule);

        ArgumentCaptor<DigestGenerationRequest> captor = ArgumentCaptor.forClass(DigestGenerationRequest.class);
        verify(harness).generateDigest(captor.capture());
        DigestGenerationRequest request = captor.getValue();
        assertEquals(1L, request.userId());
        assertEquals(ZoneId.of("Europe/Samara"), request.timezone());
        assertEquals(10L, request.scheduleId());
        assertEquals("Ежедневная сводка за неделю", request.scheduleTitle());
        assertEquals(fixedNow.minus(Duration.ofDays(7)), request.periodFrom());
        assertEquals(fixedNow, request.periodTo());
        assertEquals(168, request.periodHours());
        assertEquals(List.of("Jira (id=1)", "News (id=2)"), request.activeSourceNames());
        assertTrue(request.sourceData().contains("jira-week"));
        assertTrue(request.sourceData().contains("news-week"));
        assertEquals(1, request.extraTools().size());
        assertEquals("list_updates", request.extraTools().getFirst().getToolDefinition().name());

        verify(digestService).save(owner, schedule, schedule.getTitle(), "Готовая сводка");
    }

    @Test
    void defaultSchedulePeriodUses24Hours() {
        User owner = user(1L, "Europe/Moscow");
        McpServer jira = server(1L, owner, "Jira", "http://127.0.0.1:8091/mcp/jira", McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(11L)
                .user(owner)
                .title("Ежедневная сводка")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Сводка")
                .mcpServers(Set.of(jira))
                .build();

        Map<String, Object> expectedArgs = Map.of(
                "from", fixedNow.minus(Duration.ofHours(24)).toString(),
                "to", fixedNow.toString()
        );
        when(client.callTool(eq(URI.create(jira.getUrl())), isNull(), eq("list_updates"), eq(expectedArgs)))
                .thenReturn(new CallToolResult(List.of(new TextContent("jira-day")), false, null, null));
        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenReturn("Дневная сводка");

        task.execute(schedule);

        ArgumentCaptor<DigestGenerationRequest> captor = ArgumentCaptor.forClass(DigestGenerationRequest.class);
        verify(harness).generateDigest(captor.capture());
        assertEquals(24, captor.getValue().periodHours());
        assertEquals(fixedNow.minus(Duration.ofHours(24)), captor.getValue().periodFrom());
        verify(digestService).save(owner, schedule, schedule.getTitle(), "Дневная сводка");
    }

    @Test
    void skipsInactiveAndForeignServersAndAppendsUnavailableNotice() {
        User owner = user(1L, "Europe/Moscow");
        User other = user(2L, "Europe/Moscow");
        McpServer active = server(1L, owner, "Jira", "http://127.0.0.1:8091/mcp/jira", McpStatus.ACTIVE);
        McpServer errored = server(2L, owner, "Mail", "http://127.0.0.1:8091/mcp/mail", McpStatus.ERROR);
        McpServer foreign = server(3L, other, "Foreign", "http://127.0.0.1:8091/mcp/foreign", McpStatus.ACTIVE);
        McpServer failing = server(4L, owner, "News", "http://127.0.0.1:8091/mcp/news", McpStatus.ACTIVE);

        Schedule schedule = Schedule.builder()
                .id(12L)
                .user(owner)
                .title("Частичная")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Сводка")
                .mcpServers(Set.of(active, errored, foreign, failing))
                .build();

        when(client.callTool(eq(URI.create(active.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("jira-ok")), false, null, null));
        when(client.callTool(eq(URI.create(failing.getUrl())), isNull(), eq("list_updates"), any()))
                .thenThrow(new RuntimeException("boom"));
        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenReturn("Частичный дайджест");

        task.execute(schedule);

        ArgumentCaptor<DigestGenerationRequest> captor = ArgumentCaptor.forClass(DigestGenerationRequest.class);
        verify(harness).generateDigest(captor.capture());
        assertEquals(List.of("Jira (id=1)", "News (id=4)"), captor.getValue().activeSourceNames());
        verify(client, never()).callTool(eq(URI.create(errored.getUrl())), any(), anyString(), any());
        verify(client, never()).callTool(eq(URI.create(foreign.getUrl())), any(), anyString(), any());

        verify(digestService).save(owner, schedule, "Частичная",
                "Частичный дайджест\n\nНе удалось опросить источники: Mail, Foreign, News");
    }

    @Test
    void throwsWhenAllSourcesFail() {
        User owner = user(1L, "Europe/Moscow");
        McpServer active = server(1L, owner, "Jira", "http://127.0.0.1:8091/mcp/jira", McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(13L)
                .user(owner)
                .title("Сбойная")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Сводка")
                .mcpServers(Set.of(active))
                .build();

        when(client.callTool(eq(URI.create(active.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("error")), true, null, null));

        assertThrows(IllegalStateException.class, () -> task.execute(schedule));
        verifyNoInteractions(harness, digestService);
    }

    @Test
    void scheduleWithoutMcpServersStillPassesRequestWithHistoryAccess() {
        User owner = user(1L, "Europe/Moscow");
        Schedule schedule = Schedule.builder()
                .id(14L)
                .user(owner)
                .title("Без источников")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Сводка по истории")
                .periodHours(72)
                .mcpServers(Set.of())
                .build();

        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenReturn("Итог");

        task.execute(schedule);

        ArgumentCaptor<DigestGenerationRequest> captor = ArgumentCaptor.forClass(DigestGenerationRequest.class);
        verify(harness).generateDigest(captor.capture());
        DigestGenerationRequest request = captor.getValue();
        assertNull(request.sourceData());
        assertTrue(request.activeSourceNames().isEmpty());
        assertTrue(request.extraTools().isEmpty());
        assertEquals(72, request.periodHours());
        assertEquals(14L, request.scheduleId());
        verify(digestService).save(owner, schedule, "Без источников", "Итог");
    }

    @Test
    void omitsRecoveredSourceFromUnavailableWhenModelFetchesFullPeriod() {
        User owner = user(1L, "Europe/Moscow");
        McpServer jira = server(1L, owner, "Jira", "http://127.0.0.1:8091/mcp/jira", McpStatus.ACTIVE);
        McpServer gitlab = server(2L, owner, "GitLab", "http://127.0.0.1:8091/mcp/gitlab", McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(15L)
                .user(owner)
                .title("Ежедневная")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Сводка")
                .periodHours(24)
                .mcpServers(Set.of(jira, gitlab))
                .build();

        when(client.callTool(eq(URI.create(jira.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("jira-ok")), false, null, null));
        when(client.callTool(eq(URI.create(gitlab.getUrl())), isNull(), eq("list_updates"), any()))
                .thenThrow(new RuntimeException("temporary failure"))
                .thenReturn(new CallToolResult(List.of(new TextContent("gitlab-recovered")), false, null, null));

        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenAnswer(call -> {
            DigestGenerationRequest req = call.getArgument(0);
            String toolResult = req.extraTools().getFirst().call(
                    "{\"from\":\"" + req.periodFrom() + "\",\"to\":\"" + req.periodTo() + "\",\"sourceId\":2}");
            assertTrue(toolResult.contains("gitlab-recovered"));
            return "Готовая сводка";
        });

        task.execute(schedule);

        verify(digestService).save(owner, schedule, "Ежедневная", "Готовая сводка");
    }

    @Test
    void keepsSourceInUnavailableWhenModelOnlyFetchesPartialPeriod() {
        User owner = user(1L, "Europe/Moscow");
        McpServer jira = server(1L, owner, "Jira", "http://127.0.0.1:8091/mcp/jira", McpStatus.ACTIVE);
        McpServer gitlab = server(2L, owner, "GitLab", "http://127.0.0.1:8091/mcp/gitlab", McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(16L)
                .user(owner)
                .title("Ежедневная")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Сводка")
                .periodHours(24)
                .mcpServers(Set.of(jira, gitlab))
                .build();

        when(client.callTool(eq(URI.create(jira.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("jira-ok")), false, null, null));
        when(client.callTool(eq(URI.create(gitlab.getUrl())), isNull(), eq("list_updates"), any()))
                .thenThrow(new RuntimeException("temporary failure"))
                .thenReturn(new CallToolResult(List.of(new TextContent("gitlab-partial")), false, null, null));

        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenAnswer(call -> {
            DigestGenerationRequest req = call.getArgument(0);
            Instant mid = req.periodFrom().plus(Duration.ofHours(12));
            req.extraTools().getFirst().call(
                    "{\"from\":\"" + req.periodFrom() + "\",\"to\":\"" + mid + "\",\"sourceId\":2}");
            return "Готовая сводка";
        });

        task.execute(schedule);

        verify(digestService).save(owner, schedule, "Ежедневная",
                "Готовая сводка\n\nНе удалось опросить источники: GitLab");
    }

    @Test
    void keepsExcludedInactiveSourceInUnavailableEvenIfActiveSourceWithSameNameSucceeds() {
        User owner = user(1L, "Europe/Moscow");
        McpServer inactiveGitlab = server(2L, owner, "GitLab", "http://127.0.0.1:8091/mcp/gitlab-old", McpStatus.ERROR);
        McpServer activeGitlab = server(3L, owner, "GitLab", "http://127.0.0.1:8091/mcp/gitlab-new", McpStatus.ACTIVE);
        Schedule schedule = Schedule.builder()
                .id(17L)
                .user(owner)
                .title("С дубликатом")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Сводка")
                .periodHours(24)
                .mcpServers(Set.of(inactiveGitlab, activeGitlab))
                .build();

        when(client.callTool(eq(URI.create(activeGitlab.getUrl())), isNull(), eq("list_updates"), any()))
                .thenReturn(new CallToolResult(List.of(new TextContent("gitlab-ok")), false, null, null));
        when(harness.generateDigest(any(DigestGenerationRequest.class))).thenReturn("Готовая сводка");

        task.execute(schedule);

        verify(client, never()).callTool(eq(URI.create(inactiveGitlab.getUrl())), any(), anyString(), any());
        verify(digestService).save(owner, schedule, "С дубликатом",
                "Готовая сводка\n\nНе удалось опросить источники: GitLab");
    }
}
