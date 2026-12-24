package com.digest.agent.web.api;

import com.jayway.jsonpath.JsonPath;
import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.McpStatus;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.domain.enums.RequestStatus;
import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.domain.repository.DigestRepository;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.embedding.DigestIndexWorker;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.harness.tools.DigestAgentTools;
import com.digest.agent.harness.tools.SchedulerTools;
import com.digest.agent.scheduler.ScheduleService;
import com.digest.agent.service.DigestService;
import com.digest.agent.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "console.chat.enabled=false",
        "digest.embedding.poll-delay-ms=3600000",
        "digest.scheduler.poll-delay-ms=3600000",
        "spring.ai.openai.api-key=test-key",
        "digest.embedding.api-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class ChatApiIntegrationTests {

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
    private MockMvc mockMvc;
    @Autowired
    private ChatSessionRepository sessionRepository;
    @Autowired
    private ChatMessageRepository messageRepository;
    @Autowired
    private DigestRepository digestRepository;
    @Autowired
    private ScheduleRepository scheduleRepository;
    @Autowired
    private McpServerRepository mcpServerRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private UserService userService;
    @Autowired
    private ScheduleService scheduleService;
    @Autowired
    private DigestService digestService;
    @Autowired
    private SchedulerTools schedulerTools;

    @Autowired
    private ChatRequestRecovery recovery;

    @MockitoBean
    private AgentHarnessService harness;
    @MockitoBean
    private DigestIndexWorker indexWorker;

    @BeforeEach
    void clean() {
        digestRepository.deleteAll();
        scheduleRepository.deleteAll();
        mcpServerRepository.deleteAll();
        messageRepository.deleteAll();
        sessionRepository.deleteAll();
    }

    @Test
    void createsListsAndReturnsSession() throws Exception {
        String body = mockMvc.perform(post("/api/sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Релизы Aurora\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Релизы Aurora"))
                .andExpect(jsonPath("$.latestRequest").value(nullValue()))
                .andReturn().getResponse().getContentAsString();

        String id = JsonPath.read(body, "$.id");

        mockMvc.perform(get("/api/sessions/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));

        mockMvc.perform(get("/api/sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        mockMvc.perform(get("/api/sessions/999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("SESSION_NOT_FOUND"));
    }

    @Test
    void acceptsMessageAndPublishesAnswer() throws Exception {
        ChatSession session = createSession("Диалог");
        when(harness.runChatTurn(anyLong(), any())).thenAnswer(invocation -> {
            Long sessionId = invocation.getArgument(0);
            return messageRepository.save(ChatMessage.builder()
                    .session(sessionRepository.getReferenceById(sessionId))
                    .role(MessageRole.assistant)
                    .content("Подключён один источник.")
                    .build());
        });

        String body = mockMvc.perform(post("/api/sessions/" + session.getId() + "/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Какие источники подключены?\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("queued"))
                .andExpect(jsonPath("$.userMessageId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        String requestId = JsonPath.read(body, "$.requestId");

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                mockMvc.perform(get("/api/sessions/" + session.getId() + "/requests/" + requestId))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("succeeded"))
                        .andExpect(jsonPath("$.assistantMessageId").isNotEmpty()));

        String history = mockMvc.perform(get("/api/sessions/" + session.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].role").value("assistant"))
                .andExpect(jsonPath("$.items[1].requestId").value(requestId))
                .andExpect(jsonPath("$.latestRequest.status").value("succeeded"))
                .andReturn().getResponse().getContentAsString();

        assertThat(Instant.parse(JsonPath.read(history, "$.latestRequest.updatedAt")))
                .isAfterOrEqualTo(Instant.parse(JsonPath.read(history, "$.latestRequest.createdAt")));
    }

    @Test
    void rejectsEmptyMessageWithValidationError() throws Exception {
        ChatSession session = createSession("Диалог");

        mockMvc.perform(post("/api/sessions/" + session.getId() + "/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details[0].field").value("content"));
    }

    @Test
    void publishesScheduledDigestIntoOriginSessionHistory() throws Exception {
        User user = userService.getDefaultUser();
        ChatSession session = createSession("Диалог с расписанием");
        var schedule = scheduleService.createSchedule(user.getId(), "Утренний дайджест",
                "0 0 9 * * *", "Собери сводку", List.of());
        scheduleService.attachOriginSession(user.getId(), schedule.getId(), session.getId());
        digestService.save(user, schedule, "Утренний дайджест", "## Сводка\nРелиз перенесён.");

        mockMvc.perform(get("/api/sessions/" + session.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].kind").value("digest"))
                .andExpect(jsonPath("$.items[0].digest.id").isNotEmpty())
                .andExpect(jsonPath("$.items[0].content").value("## Сводка\nРелиз перенесён."));
    }

    @Test
    void listsAndReadsDigests() throws Exception {
        User user = userService.getDefaultUser();
        var schedule = scheduleService.createSchedule(user.getId(), "Дайджест",
                "0 0 9 * * *", "Собери сводку", List.of());
        var digest = digestService.save(user, schedule, "Дайджест", "Текст сводки");

        mockMvc.perform(get("/api/digests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(digest.getId().toString()))
                .andExpect(jsonPath("$.items[0].scheduleId").value(schedule.getId().toString()));

        mockMvc.perform(get("/api/digests/" + digest.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("Текст сводки"));

        mockMvc.perform(get("/api/digests/999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DIGEST_NOT_FOUND"));
    }

    @Test
    void rejectsInvalidPagination() throws Exception {
        mockMvc.perform(get("/api/sessions").param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        mockMvc.perform(get("/api/sessions").param("cursor", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_CURSOR"));
    }

    @Test
    void marksInterruptedRequestAfterRestart() throws Exception {
        ChatSession session = createSession("Прерванный запрос");
        UUID requestId = UUID.randomUUID();
        messageRepository.save(ChatMessage.builder()
                .session(session)
                .role(MessageRole.user)
                .content("вопрос")
                .requestId(requestId)
                .requestStatus(RequestStatus.running)
                .createdAt(Instant.now().minusSeconds(60))
                .done(false)
                .build());

        recovery.recoverInterruptedRequests();

        String body = mockMvc.perform(get("/api/sessions/" + session.getId() + "/requests/" + requestId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("failed"))
                .andExpect(jsonPath("$.error.code").value("REQUEST_INTERRUPTED"))
                .andReturn().getResponse().getContentAsString();

        Instant created = Instant.parse(JsonPath.read(body, "$.createdAt"));
        Instant updated = Instant.parse(JsonPath.read(body, "$.updatedAt"));
        assertThat(updated).isAfter(created);
    }

    @Test
    void returnsDeletedScheduleAndHidesItFromList() throws Exception {
        User user = userService.getDefaultUser();
        var schedule = scheduleService.createSchedule(user.getId(), "Удаляемое",
                "0 0 9 * * *", "Собери сводку", List.of());
        scheduleService.deleteSchedule(user.getId(), schedule.getId());

        mockMvc.perform(get("/api/schedules/" + schedule.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("deleted"))
                .andExpect(jsonPath("$.nextRunAt").value(nullValue()));

        mockMvc.perform(get("/api/schedules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void exposesLastScheduledError() throws Exception {
        User user = userService.getDefaultUser();
        var schedule = scheduleService.createSchedule(user.getId(), "С ошибкой",
                "0 0 9 * * *", "Собери сводку", List.of());
        scheduleRepository.recordFailure(schedule.getId(), "DIGEST_GENERATION_FAILED",
                "Не удалось получить данные источников.", Instant.now());

        mockMvc.perform(get("/api/schedules/" + schedule.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastError.code").value("DIGEST_GENERATION_FAILED"))
                .andExpect(jsonPath("$.lastError.message").value("Не удалось получить данные источников."));
    }

    @Test
    void emptyHistoryHasZeroCursor() throws Exception {
        ChatSession session = createSession("Пустой");

        mockMvc.perform(get("/api/sessions/" + session.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.nextAfterSequence").value("0"))
                .andExpect(jsonPath("$.hasMore").value(false));

        assertThat(messageRepository.findBySessionIdOrderByCreatedAtAsc(session.getId())).isEmpty();
    }

    @Test
    void pagesHistoryBySequence() throws Exception {
        ChatSession session = createSession("История");
        for (int number = 1; number <= 3; number++) {
            messageRepository.save(ChatMessage.builder()
                    .session(session)
                    .role(MessageRole.user)
                    .content("Сообщение " + number)
                    .build());
        }
        String url = "/api/sessions/" + session.getId() + "/messages";

        mockMvc.perform(get(url).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].content").value("Сообщение 2"))
                .andExpect(jsonPath("$.items[1].content").value("Сообщение 3"))
                .andExpect(jsonPath("$.nextBeforeSequence").value("2"))
                .andExpect(jsonPath("$.nextAfterSequence").value("3"))
                .andExpect(jsonPath("$.hasMore").value(false));

        mockMvc.perform(get(url).param("beforeSequence", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].content").value("Сообщение 1"))
                .andExpect(jsonPath("$.nextBeforeSequence").value(nullValue()))
                .andExpect(jsonPath("$.nextAfterSequence").value(nullValue()));

        mockMvc.perform(get(url).param("afterSequence", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].content").value("Сообщение 3"))
                .andExpect(jsonPath("$.nextAfterSequence").value("3"));

        mockMvc.perform(get(url).param("beforeSequence", "2").param("afterSequence", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        mockMvc.perform(get(url).param("afterSequence", "999"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_CURSOR"));

        ChatSession longHistory = createSession("Длинная история");
        for (int number = 1; number <= 5; number++) {
            messageRepository.save(ChatMessage.builder()
                    .session(longHistory)
                    .role(MessageRole.user)
                    .content("Запись " + number)
                    .build());
        }
        String longUrl = "/api/sessions/" + longHistory.getId() + "/messages";

        mockMvc.perform(get(longUrl).param("beforeSequence", "5").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].content").value("Запись 3"))
                .andExpect(jsonPath("$.items[1].content").value("Запись 4"))
                .andExpect(jsonPath("$.nextBeforeSequence").value("3"))
                .andExpect(jsonPath("$.nextAfterSequence").value(nullValue()));

        mockMvc.perform(get(longUrl).param("beforeSequence", "3").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.nextBeforeSequence").value(nullValue()));

        mockMvc.perform(get(longUrl).param("afterSequence", "2").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].content").value("Запись 3"))
                .andExpect(jsonPath("$.hasMore").value(true));

        mockMvc.perform(get(longUrl).param("afterSequence", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.nextAfterSequence").value("5"));
    }

    @Test
    void publishesDigestOnlyIntoOriginSession() throws Exception {
        User user = userService.getDefaultUser();
        ChatSession origin = createSession("Исходный диалог");
        ChatSession other = createSession("Другой диалог");
        var schedule = scheduleService.createSchedule(user.getId(), "Утренний дайджест",
                "0 0 9 * * *", "Собери сводку", List.of());
        scheduleService.attachOriginSession(user.getId(), schedule.getId(), origin.getId());
        Digest digest = digestService.save(user, schedule, "Утренний дайджест", "## Сводка\nРелиз перенесён.");

        mockMvc.perform(get("/api/sessions/" + origin.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].kind").value("digest"))
                .andExpect(jsonPath("$.items[0].id").value(
                        Long.toString(HistoryQuery.DIGEST_ITEM_ID_BASE + digest.getId())))
                .andExpect(jsonPath("$.items[0].digest.id").value(digest.getId().toString()))
                .andExpect(jsonPath("$.items[0].digest.scheduleId").value(schedule.getId().toString()));

        mockMvc.perform(get("/api/sessions/" + origin.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));

        mockMvc.perform(get("/api/sessions/" + other.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void exposesSameDigestInHistoryAndDigestsApi() throws Exception {
        User user = userService.getDefaultUser();
        ChatSession session = createSession("Диалог с расписанием");
        var schedule = scheduleService.createSchedule(user.getId(), "Утренний дайджест",
                "0 0 9 * * *", "Собери сводку", List.of());
        scheduleService.attachOriginSession(user.getId(), schedule.getId(), session.getId());
        Digest digest = digestService.save(user, schedule, "Утренний дайджест", "## Сводка\nРелиз перенесён.");

        mockMvc.perform(get("/api/digests/" + digest.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduleId").value(schedule.getId().toString()))
                .andExpect(jsonPath("$.content").value("## Сводка\nРелиз перенесён."));

        mockMvc.perform(get("/api/digests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(digest.getId().toString()));

        mockMvc.perform(get("/api/sessions/" + session.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].digest.id").value(digest.getId().toString()))
                .andExpect(jsonPath("$.items[0].content").value("## Сводка\nРелиз перенесён."));

        assertThat(digestRepository.count()).isEqualTo(1);
    }

    @Test
    void publishesDigestWhileAgentAnswerIsPrepared() throws Exception {
        User user = userService.getDefaultUser();
        ChatSession session = createSession("Диалог с одновременной сводкой");
        var schedule = scheduleService.createSchedule(user.getId(), "Дайджест",
                "0 0 9 * * *", "Собери сводку", List.of());
        scheduleService.attachOriginSession(user.getId(), schedule.getId(), session.getId());

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(harness.runChatTurn(anyLong(), any())).thenAnswer(invocation -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            Long sessionId = invocation.getArgument(0);
            return messageRepository.save(ChatMessage.builder()
                    .session(sessionRepository.getReferenceById(sessionId))
                    .role(MessageRole.assistant)
                    .content("Ответ агента.")
                    .build());
        });

        String body = mockMvc.perform(post("/api/sessions/" + session.getId() + "/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Что нового?\"}"))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String requestId = JsonPath.read(body, "$.requestId");
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        digestService.save(user, schedule, "Дайджест", "## Сводка");

        mockMvc.perform(get("/api/sessions/" + session.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].kind").value("digest"));

        release.countDown();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            String history = mockMvc.perform(get("/api/sessions/" + session.getId() + "/messages"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(3))
                    .andExpect(jsonPath("$.items[2].role").value("assistant"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(JsonPath.<List<String>>read(history, "$.items[*].sequence"))
                    .containsExactly("1", "2", "3");
            mockMvc.perform(get("/api/sessions/" + session.getId() + "/requests/" + requestId))
                    .andExpect(jsonPath("$.status").value("succeeded"));
        });
    }

    @Test
    void rejectsSecondRequestWhileFirstIsRunning() throws Exception {
        ChatSession session = createSession("Занятый диалог");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(harness.runChatTurn(anyLong(), any())).thenAnswer(invocation -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        });

        mockMvc.perform(post("/api/sessions/" + session.getId() + "/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Первый вопрос\"}"))
                .andExpect(status().isAccepted());
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        mockMvc.perform(post("/api/sessions/" + session.getId() + "/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Второй вопрос\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REQUEST_IN_PROGRESS"))
                .andExpect(jsonPath("$.error.retryable").value(true));

        assertThat(messageRepository.findBySessionIdOrderByCreatedAtAsc(session.getId())).hasSize(1);
        release.countDown();
    }

    @Test
    void returnsAgentErrorForFailedRequest() throws Exception {
        ChatSession session = createSession("Сбой модели");
        when(harness.runChatTurn(anyLong(), any())).thenThrow(new IllegalStateException("провайдер вернул 500"));

        String body = mockMvc.perform(post("/api/sessions/" + session.getId() + "/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Ответь\"}"))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String requestId = JsonPath.read(body, "$.requestId");

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                mockMvc.perform(get("/api/sessions/" + session.getId() + "/requests/" + requestId))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("failed"))
                        .andExpect(jsonPath("$.assistantMessageId").value(nullValue()))
                        .andExpect(jsonPath("$.error.code").value("AGENT_FAILED"))
                        .andExpect(jsonPath("$.error.retryable").value(false))
                        .andExpect(jsonPath("$.error.message").value(
                                "Не удалось получить ответ агента. Проверьте историю перед новой отправкой: "
                                        + "часть действий могла выполниться.")));

        String failed = mockMvc.perform(get("/api/sessions/" + session.getId() + "/requests/" + requestId))
                .andReturn().getResponse().getContentAsString();
        assertThat(Instant.parse(JsonPath.read(failed, "$.updatedAt")))
                .isAfterOrEqualTo(Instant.parse(JsonPath.read(failed, "$.createdAt")));
    }

    @Test
    void returnsScheduleParametersAndSources() throws Exception {
        User user = userService.getDefaultUser();
        McpServer source = mcpServerRepository.save(McpServer.builder()
                .user(user)
                .name("MCP релизов Aurora")
                .url("https://releases.aurora.example/mcp")
                .status(McpStatus.ACTIVE)
                .build());
        var schedule = scheduleService.createSchedule(user.getId(), "Утренние релизы Aurora",
                "0 0 9 * * *", "Собери сводку по релизам Aurora", List.of(source.getId()));

        mockMvc.perform(get("/api/schedules/" + schedule.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Утренние релизы Aurora"))
                .andExpect(jsonPath("$.state").value("active"))
                .andExpect(jsonPath("$.cronExpression").value("0 0 9 * * *"))
                .andExpect(jsonPath("$.timezone").value(user.getTimezone()))
                .andExpect(jsonPath("$.promptTemplate").value("Собери сводку по релизам Aurora"))
                .andExpect(jsonPath("$.sources[0].id").value(source.getId().toString()))
                .andExpect(jsonPath("$.sources[0].name").value("MCP релизов Aurora"))
                .andExpect(jsonPath("$.sources[0].url").value("https://releases.aurora.example/mcp"))
                .andExpect(jsonPath("$.sources[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.lastRunAt").value(nullValue()))
                .andExpect(jsonPath("$.nextRunAt").isNotEmpty())
                .andExpect(jsonPath("$.lastError").value(nullValue()))
                .andExpect(jsonPath("$.originSessionId").value(nullValue()));

        mockMvc.perform(get("/api/schedules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(schedule.getId().toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void listsOnlyActiveSchedulesInRunOrder() {
        User user = userService.getDefaultUser();
        User other = userRepository.save(User.builder()
                .username("other-" + UUID.randomUUID())
                .timezone("UTC")
                .build());
        ToolContext context = new ToolContext(Map.of(
                DigestAgentTools.CTX_USER_ID, user.getId(),
                DigestAgentTools.CTX_TIMEZONE, "UTC"));
        Instant runAt = Instant.parse("2099-01-01T09:00:00Z");
        saveSchedule(other, "Чужое", runAt, true, null);
        saveSchedule(user, "Приостановленное", runAt, false, null);
        saveSchedule(user, "Удалённое", runAt, true, Instant.now());

        assertThat(schedulerTools.listActiveSchedules(context)).isEqualTo("Активных расписаний пока нет.");

        Schedule later = saveSchedule(user, "Позднее", runAt.plusSeconds(3600), true, null);
        Schedule first = saveSchedule(user, "Первое", runAt, true, null);
        Schedule second = saveSchedule(user, "Второе", runAt, true, null);

        assertThat(scheduleService.listActiveSchedules(user.getId()))
                .extracting(Schedule::getId)
                .containsExactly(first.getId(), second.getId(), later.getId());
        assertThat(schedulerTools.listActiveSchedules(context))
                .containsSubsequence("Первое", "Второе", "Позднее")
                .doesNotContain("Чужое", "Приостановленное", "Удалённое");
    }

    private Schedule saveSchedule(User user, String title, Instant nextRunAt, boolean active, Instant deletedAt) {
        return scheduleRepository.save(Schedule.builder()
                .user(user)
                .title(title)
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Собери сводку")
                .nextRunAt(nextRunAt)
                .isActive(active)
                .deletedAt(deletedAt)
                .build());
    }

    @Test
    void limitsSessionsDigestsAndSchedulesToOwner() throws Exception {
        User other = userRepository.save(User.builder()
                .username("other-" + UUID.randomUUID())
                .timezone("UTC")
                .build());
        ChatSession foreignSession = sessionRepository.save(ChatSession.builder()
                .user(other)
                .title("Чужой диалог")
                .build());
        var foreignSchedule = scheduleService.createSchedule(other.getId(), "Чужое расписание",
                "0 0 9 * * *", "Собери сводку", List.of());
        Digest foreignDigest = digestService.save(other, foreignSchedule, "Чужая сводка", "Текст");

        mockMvc.perform(get("/api/sessions/" + foreignSession.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("SESSION_NOT_FOUND"));
        mockMvc.perform(get("/api/sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        mockMvc.perform(get("/api/schedules/" + foreignSchedule.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("SCHEDULE_NOT_FOUND"));
        mockMvc.perform(get("/api/schedules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        mockMvc.perform(get("/api/digests/" + foreignDigest.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DIGEST_NOT_FOUND"));
        mockMvc.perform(get("/api/digests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void rejectsWrongContentTypeBrokenJsonAndBadIds() throws Exception {
        mockMvc.perform(post("/api/sessions")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("Новый диалог"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"));

        mockMvc.perform(post("/api/sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": 42}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details[0].field").value("title"))
                .andExpect(jsonPath("$.error.details[0].message").value("Ожидается строка или null."));

        mockMvc.perform(post("/api/sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unknown\": 1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details[0].field").value("unknown"));

        mockMvc.perform(get("/api/sessions").param("unknown", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details[0].field").value("unknown"));

        mockMvc.perform(get("/api/sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        mockMvc.perform(get("/api/sessions/not-an-id"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details[0].field").value("sessionId"))
                .andExpect(jsonPath("$.error.details[0].message")
                        .value("ID должен быть положительным целым числом."));
    }

    @Test
    void returnsFinalAssistantMessageForTurnWithToolCalls() throws Exception {
        ChatSession session = createSession("Диалог с инструментом");
        when(harness.runChatTurn(anyLong(), any())).thenAnswer(invocation -> {
            Long sessionId = invocation.getArgument(0);
            ChatSession current = sessionRepository.getReferenceById(sessionId);
            messageRepository.save(ChatMessage.builder()
                    .session(current)
                    .role(MessageRole.assistant)
                    .toolCalls("[{\"id\":\"call_1\",\"name\":\"list_sources\",\"arguments\":\"{}\"}]")
                    .build());
            messageRepository.save(ChatMessage.builder()
                    .session(current)
                    .role(MessageRole.tool)
                    .toolCallId("call_1")
                    .content("[]")
                    .build());
            return messageRepository.save(ChatMessage.builder()
                    .session(current)
                    .role(MessageRole.assistant)
                    .content("Источников нет.")
                    .build());
        });

        String body = mockMvc.perform(post("/api/sessions/" + session.getId() + "/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Какие источники?\"}"))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String requestId = JsonPath.read(body, "$.requestId");

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                mockMvc.perform(get("/api/sessions/" + session.getId() + "/requests/" + requestId))
                        .andExpect(jsonPath("$.status").value("succeeded")));

        List<ChatMessage> turn = messageRepository.findBySessionIdAndRequestIdOrderByCreatedAtAscIdAsc(
                session.getId(), UUID.fromString(requestId));
        String finalMessageId = turn.get(turn.size() - 1).getId().toString();

        mockMvc.perform(get("/api/sessions/" + session.getId() + "/requests/" + requestId))
                .andExpect(jsonPath("$.assistantMessageId").value(finalMessageId));

        mockMvc.perform(get("/api/sessions/" + session.getId() + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[1].toolCalls[0].name").value("list_sources"))
                .andExpect(jsonPath("$.items[1].toolCalls[0].arguments").isEmpty())
                .andExpect(jsonPath("$.items[1].requestId").value(requestId))
                .andExpect(jsonPath("$.items[2].toolCallId").value("call_1"))
                .andExpect(jsonPath("$.items[2].requestId").value(requestId))
                .andExpect(jsonPath("$.items[3].id").value(finalMessageId))
                .andExpect(jsonPath("$.items[3].requestId").value(requestId));
    }

    @Test
    void linksScheduleCreatedByAgentToDialog() throws Exception {
        User user = userService.getDefaultUser();
        ChatSession session = createSession("Диалог с агентом");

        String reply = schedulerTools.createSchedule("Дайджест по релизам", "0 0 9 * * *",
                "Собери сводку", List.of(), null, new ToolContext(Map.of(
                        DigestAgentTools.CTX_USER_ID, user.getId(),
                        DigestAgentTools.CTX_TIMEZONE, user.getTimezone(),
                        DigestAgentTools.CTX_SESSION_ID, session.getId())));

        assertThat(reply).contains("Расписание создано");

        mockMvc.perform(get("/api/schedules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].title").value("Дайджест по релизам"))
                .andExpect(jsonPath("$.items[0].originSessionId").value(session.getId().toString()));
    }

    @Test
    void pagesDigestsAndSchedulesByCursor() throws Exception {
        User user = userService.getDefaultUser();
        digestService.save(user, null, "Первый", "Текст 1");
        Digest second = digestService.save(user, null, "Второй", "Текст 2");
        Digest third = digestService.save(user, null, "Третий", "Текст 3");

        mockMvc.perform(get("/api/digests").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(third.getId().toString()))
                .andExpect(jsonPath("$.items[1].id").value(second.getId().toString()))
                .andExpect(jsonPath("$.nextCursor").value(second.getId().toString()));

        mockMvc.perform(get("/api/digests").param("limit", "2").param("cursor", second.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].title").value("Первый"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        for (int number = 1; number <= 3; number++) {
            scheduleService.createSchedule(user.getId(), "Расписание " + number,
                    "0 0 9 * * *", "Собери сводку", List.of());
        }

        String firstPage = mockMvc.perform(get("/api/schedules").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].title").value("Расписание 3"))
                .andExpect(jsonPath("$.items[1].title").value("Расписание 2"))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(firstPage, "$.nextCursor");
        assertThat(cursor).isNotEmpty();

        mockMvc.perform(get("/api/schedules").param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].title").value("Расписание 1"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    private ChatSession createSession(String title) {
        return sessionRepository.save(ChatSession.builder()
                .user(userService.getDefaultUser())
                .title(title)
                .build());
    }
}
