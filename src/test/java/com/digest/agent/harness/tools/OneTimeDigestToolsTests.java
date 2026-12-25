package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.mcp.McpSourceClient;
import com.digest.agent.service.DigestGenerator;
import com.digest.agent.service.DigestService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OneTimeDigestToolsTests {
    private final User user = User.builder().id(21L).build();
    private final ToolContext context = new ToolContext(Map.of("userId", 21L, "timezone", "Europe/Samara"));
    private final McpServer news = source(1L, "Новости");
    private final McpServer mail = source(2L, "Почта");
    private final McpServerRepository servers = mock(McpServerRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final McpSourceClient mcp = mock(McpSourceClient.class);
    private final ChatModel model = mock(ChatModel.class);
    private final DigestService digests = mock(DigestService.class);
    private final OneTimeDigestTools tools = new OneTimeDigestTools(servers, users,
            new DigestGenerator(model, mcp, JsonMapper.builder().build()), digests);

    private McpServer source(long id, String name) {
        return McpServer.builder().id(id).user(user).name(name).url("https://example.org/mcp/" + id).build();
    }

    @BeforeEach
    void setup() {
        when(users.findById(21L)).thenReturn(Optional.of(user));
        when(servers.findByUserIdAndIdIn(21L, Set.of(1L))).thenReturn(List.of(news));
        when(servers.findByUserIdAndIdIn(21L, Set.of(1L, 2L))).thenReturn(List.of(news, mail));
        when(digests.save(eq(user), isNull(), eq("События"), anyString())).thenAnswer(call ->
                Digest.builder().id(17L).content(call.getArgument(3)).build());
    }

    private String create(Long... ids) {
        return tools.createOneTimeDigest("События", "Кратко", List.of(ids), 72, null, null, context);
    }

    @Test
    void queriesTheSameThreeDaysAndSavesPartialResultAfterTransportFailure() {
        when(mcp.callTool(eq(URI.create(news.getUrl())), eq("list_updates"), anyMap()))
                .thenReturn(CallToolResult.builder().structuredContent(Map.of("event", "Релиз")).build());
        when(mcp.callTool(eq(URI.create(mail.getUrl())), eq("list_updates"), anyMap()))
                .thenThrow(new IllegalStateException("internal details"));
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(
                List.of(new Generation(new AssistantMessage("Состоялся релиз.")))));

        String result = create(1L, 2L);

        ArgumentCaptor<Map<String, Object>> args = ArgumentCaptor.captor();
        verify(mcp, times(2)).callTool(any(), eq("list_updates"), args.capture());
        assertThat(args.getAllValues().getFirst()).isEqualTo(args.getAllValues().getLast());
        var from = Instant.parse((String) args.getValue().get("from"));
        var to = Instant.parse((String) args.getValue().get("to"));
        assertThat(Duration.between(from, to)).isEqualTo(Duration.ofDays(3));
        var prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(model).call(prompt.capture());
        assertThat(prompt.getValue().getContents()).contains("Новости", "Релиз").doesNotContain("internal details");
        String expected = "Состоялся релиз.\n\nНе удалось опросить источники: Почта";
        verify(digests).save(user, null, "События", expected);
        assertThat(result).isEqualTo(expected + "\n\n[Открыть сводку](/digests/17)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", " [  ] ", " "})
    void savesSuccessfulEmptyCheckWithoutAskingModel(String payload) {
        when(mcp.callTool(any(), anyString(), anyMap())).thenReturn(CallToolResult.builder()
                .addTextContent(payload).build());

        String result = create(1L);

        assertThat(result).contains("обновлений нет", "/digests/17").doesNotContain("Не удалось");
        verify(digests).save(eq(user), isNull(), eq("События"), contains("обновлений нет"));
        verifyNoInteractions(model);
    }

    @Test
    void distinguishesPartialEmptyCheckFromAllSourcesUnavailable() {
        mail.setStatus(McpStatus.UNAVAILABLE);
        when(mcp.callTool(eq(URI.create(news.getUrl())), eq("list_updates"), anyMap()))
                .thenReturn(CallToolResult.builder().content(List.of()).build());
        assertThat(create(1L, 2L)).contains("обновлений нет", "Не удалось опросить источники: Почта", "/digests/17");
        verify(mcp, times(1)).callTool(any(), anyString(), anyMap());
        verifyNoInteractions(model);
    }

    @Test
    void doesNotSaveOrGenerateIfAllSourcesFail() {
        mail.setStatus(McpStatus.ERROR);
        when(mcp.callTool(any(), anyString(), anyMap())).thenReturn(CallToolResult.builder()
                .isError(true).addTextContent("internal details").build());
        assertThat(create(1L, 2L)).contains("недоступны").doesNotContain("обновлений нет", "/digests/", "internal details");
        verify(mcp).callTool(eq(URI.create(news.getUrl())), eq("list_updates"), anyMap());
        verifyNoMoreInteractions(mcp);
        verifyNoInteractions(model, digests);
    }

    @Test
    void rejectsMissingForeignOrInvalidSourceIdsBeforeCollection() {
        when(servers.findByUserIdAndIdIn(21L, Set.of(1L, 99L))).thenReturn(List.of(news));
        assertThat(create(1L, 99L)).contains("Не все выбранные источники подключены");
        assertThat(create()).contains("Выберите");
        assertThat(create(-1L)).contains("Выберите");
        verifyNoInteractions(mcp, model, digests);
    }

    @Test
    void rejectsInvalidPeriodAndMissingContextBeforeQueryingSources() {
        assertThat(createForDates("2026-12-20", "2026-12-19")).contains("Уточните период");
        assertThat(createForDates("не дата", null)).contains("Уточните период");
        assertThat(tools.createOneTimeDigest("Тема", "Текст", List.of(1L), 0, null, null, context))
                .contains("Уточните период");
        assertThat(tools.createOneTimeDigest("Тема", "Текст", List.of(1L), null, null, null, null))
                .contains("сессии");
        verifyNoInteractions(servers, mcp, model, digests);
    }

    private String createForDates(String from, String to) {
        return tools.createOneTimeDigest("События", "Кратко", List.of(1L), null, from, to, context);
    }

    @Test
    void usesInclusiveCalendarDatesAndUserTimezone() {
        when(mcp.callTool(any(), anyString(), anyMap())).thenReturn(CallToolResult.builder().addTextContent("[]").build());
        assertThat(createForDates("2026-12-01", "2026-12-03")).contains("/digests/17");
        verify(mcp).callTool(URI.create(news.getUrl()), "list_updates",
                Map.of("from", "2026-11-30T20:00:00Z", "to", "2026-12-03T19:59:59.999999999Z"));
    }

    @Test
    void respectsLocalTimesAndExplicitUtcOffsets() {
        when(mcp.callTool(any(), anyString(), anyMap())).thenReturn(CallToolResult.builder().addTextContent("[]").build());
        assertThat(createForDates("2026-12-01T09:15", "2026-12-01T15:00:00+03:00")).contains("/digests/17");
        verify(mcp).callTool(URI.create(news.getUrl()), "list_updates",
                Map.of("from", "2026-12-01T05:15:00Z", "to", "2026-12-01T12:00:00Z"));
    }

    @Test
    void neverClaimsSuccessIfGenerationOrSavingFails() {
        when(mcp.callTool(any(), anyString(), anyMap())).thenReturn(CallToolResult.builder().addTextContent("Новости").build());
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of()),
                new ChatResponse(List.of(new Generation(new AssistantMessage("Текст")))));
        assertThat(create(1L)).contains("Не удалось сформировать").doesNotContain("/digests/");
        verifyNoInteractions(digests);
        when(digests.save(user, null, "События", "Текст")).thenThrow(new IllegalStateException("internal details"));
        assertThat(create(1L)).contains("Не удалось сохранить").doesNotContain("internal details", "/digests/");
    }
}
