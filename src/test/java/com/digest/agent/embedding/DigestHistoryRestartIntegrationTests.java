package com.digest.agent.embedding;

import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.repository.DigestChunkRepository;
import com.digest.agent.domain.repository.DigestRepository;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.service.ChatService;
import com.digest.agent.service.DigestService;
import com.digest.agent.service.UserService;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "console.chat.enabled=false",
        "digest.embedding.poll-delay-ms=3600000",
        "digest.scheduler.poll-delay-ms=3600000",
        "spring.ai.openai.api-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DigestHistoryRestartIntegrationTests {

    private static final String SCHEDULE_TITLE = "Релизы Aurora";
    private static final String PLANNED_TITLE = "Плановый выпуск";
    private static final String RELEASE_FACT = "Релиз Aurora перенесли на 25 ноября.";
    private static final String REASON_FACT = "Причина переноса релиза Aurora: сбой сборки в CI.";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final Pattern LINK = Pattern.compile("\\]\\((/digests/\\d+)\\)");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private DigestIndexService digestIndexService;
    @Autowired
    private DigestRepository digestRepository;
    @Autowired
    private DigestChunkRepository chunkRepository;
    @Autowired
    private UserService userService;
    @Autowired
    private ScheduleRepository scheduleRepository;
    @Autowired
    private DigestService digestService;
    @Autowired
    private ChatService chatService;
    @Autowired
    private JdbcClient jdbcClient;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private JsonMapper mapper;

    @MockitoBean
    private OpenRouterEmbeddingClient client;
    @MockitoBean
    private DigestIndexWorker worker;
    @MockitoBean
    private ChatModel chatModel;

    private static Long ownerId;
    private static Long plannedId;
    private static Long oneOffId;
    private static String plannedContent;
    private static String oneOffContent;
    private static final Instant plannedCreatedAt = Instant.parse("2026-11-22T10:00:00Z");
    private static final Instant oneOffCreatedAt = Instant.parse("2026-11-23T10:00:00Z");

    @Test
    @Order(1)
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void savesAndIndexesDigestsBeforeRestart() {
        var submitted = new ArrayList<Long>();
        when(worker.submit(anyLong(), anyLong())).thenAnswer(call -> {
            submitted.add(call.getArgument(0));
            return true;
        });
        when(client.embed(anyList())).thenAnswer(call -> vectors(call.getArgument(0)));

        var owner = userService.getDefaultUser();
        ownerId = owner.getId();
        var schedule = scheduleRepository.save(Schedule.builder().user(owner).title(SCHEDULE_TITLE)
                .cronExpression("0 0 9 * * *").promptTemplate("На какую дату перенесли релиз Aurora?").build());

        plannedId = digestService.save(owner, schedule, PLANNED_TITLE, RELEASE_FACT).getId();
        oneOffId = digestService.save(owner, null, "Причина переноса", REASON_FACT).getId();
        plannedContent = RELEASE_FACT;
        oneOffContent = REASON_FACT;
        assertEquals(List.of(plannedId, oneOffId), submitted);
        for (Long digestId : submitted) {
            digestIndexService.index(digestId, ownerId);
            assertNotNull(digestRepository.findById(digestId).orElseThrow().getIndexedContentHash());
            assertEquals(List.of(0), chunkRepository.findChunkIndices(digestId, ownerId));
        }

        jdbcClient.sql("UPDATE digests SET created_at = :createdAt WHERE id = :id")
                .param("createdAt", plannedCreatedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", plannedId).update();
        jdbcClient.sql("UPDATE digests SET created_at = :createdAt WHERE id = :id")
                .param("createdAt", oneOffCreatedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", oneOffId).update();
    }

    @Test
    @Order(2)
    void answersAfterRestartWithBothFactsDatesSubscriptionAndLinks() throws Exception {
        var owner = userService.getDefaultUser();
        assertEquals(ownerId, owner.getId());
        var zone = ZoneId.of(owner.getTimezone());

        when(client.embed(anyList())).thenReturn(List.of(vector(1, 0)));
        when(chatModel.call(any(Prompt.class))).thenAnswer(call -> {
            Prompt prompt = call.getArgument(0);
            var toolResponse = prompt.getInstructions().stream()
                    .filter(ToolResponseMessage.class::isInstance)
                    .map(ToolResponseMessage.class::cast)
                    .reduce((first, last) -> last);
            if (toolResponse.isPresent()) {
                var reply = toolResponse.get().getResponses().getFirst();
                assertEquals("search_digest_history", reply.name());
                return restartAnswer(reply.responseData(), zone);
            }
            String question = prompt.getInstructions().stream()
                    .filter(UserMessage.class::isInstance)
                    .map(message -> message.getText())
                    .reduce((first, last) -> last).orElseThrow();
            assertTrue(question.startsWith("Что известно"));
            return toolCall("search_digest_history", "{\"query\":\"Перенос релиза Aurora\"}");
        });

        var session = chatService.createSession("После перезапуска");
        var reply = chatService.sendMessage(session.getId(), "Что известно о переносе релиза Aurora?");
        var saved = chatService.getMessages(session.getId()).stream()
                .filter(message -> reply.getId().equals(message.getId())).findFirst().orElseThrow();
        var text = saved.getContent();
        assertEquals(reply.getContent(), text);
        assertTrue(text.contains("25 ноября"));
        assertTrue(text.contains("сбой сборки в CI"));
        assertTrue(text.contains("Подписка: «" + SCHEDULE_TITLE + "»"));
        assertFalse(text.contains("Подписка: «Разовая сводка»"));
        assertTrue(text.contains("Дата выпуска: " + DATE.withZone(zone).format(plannedCreatedAt)));
        assertTrue(text.contains("Дата выпуска: " + DATE.withZone(zone).format(oneOffCreatedAt)));

        var matcher = LINK.matcher(text);
        var links = new ArrayList<String>();
        while (matcher.find()) {
            links.add(matcher.group(1));
        }
        assertEquals(2, links.size());
        assertTrue(links.contains("/digests/" + plannedId));
        assertTrue(links.contains("/digests/" + oneOffId));
        for (String link : links) {
            String expected = link.endsWith("/" + plannedId) ? plannedContent : oneOffContent;
            mvc.perform(get(link)).andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString(expected)));
        }
    }

    private ChatResponse restartAnswer(String body, ZoneId zone) {
        JsonNode result = mapper.readTree(body);
        assertEquals("ok", result.path("status").asString());
        assertEquals(2, result.path("matches").size());
        var answer = new StringBuilder();
        for (var match : result.path("matches")) {
            Instant createdAt = Instant.parse(match.path("createdAt").asString());
            answer.append(match.path("text").asString());
            if (match.hasNonNull("scheduleTitle")) {
                answer.append(" Подписка: «").append(match.path("scheduleTitle").asString()).append("».");
            }
            answer.append(" Дата выпуска: ").append(DATE.withZone(zone).format(createdAt)).append(". [")
                    .append(match.path("title").asString()).append("](")
                    .append(match.path("digestPath").asString()).append(")\n");
        }
        return answer(answer.toString());
    }

    private ChatResponse toolCall(String name, String arguments) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                .toolCalls(List.of(new AssistantMessage.ToolCall(UUID.randomUUID().toString(),
                        "function", name, arguments))).build())));
    }

    private ChatResponse answer(String content) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
    }

    private List<float[]> vectors(List<String> input) {
        return input.stream().map(text -> vector(1, 0)).toList();
    }

    private float[] vector(float first, float second) {
        float[] vector = new float[1024];
        vector[0] = first;
        vector[1] = second;
        return vector;
    }
}
