package com.digest.agent.web.api;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.domain.enums.RequestStatus;
import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.embedding.DigestIndexWorker;
import com.digest.agent.harness.AgentHarnessService;
import com.digest.agent.harness.tools.DigestAgentTools;
import com.digest.agent.harness.tools.SchedulerTools;
import com.digest.agent.scheduler.SchedulerWorker;
import com.digest.agent.service.UserService;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "console.chat.enabled=false",
        "spring.ai.openai.api-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ScheduleCreationAtomicityIntegrationTests {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private AgentHarnessService harness;
    @Autowired private SchedulerTools schedulerTools;
    @Autowired private UserService userService;
    @Autowired private UserRepository userRepository;
    @Autowired private ChatSessionRepository sessions;
    @Autowired private ChatMessageRepository messages;
    @MockitoSpyBean private ScheduleRepository schedules;
    @Autowired private MockMvc mockMvc;
    @MockitoBean private ChatModel model;
    @MockitoBean private DigestIndexWorker indexWorker;
    @MockitoBean private SchedulerWorker schedulerWorker;

    private static Long failedSessionId;
    private static UUID failedRequestId;
    private static Long committedSessionId;
    private static UUID committedRequestId;
    private static Long committedScheduleId;

    @Test
    @Order(1)
    void savesEveryCreateOnceAndStillSavesOtherToolResponses() {
        ChatSession session = session();
        UUID requestId = pendingRequest(session);
        when(model.call(any(Prompt.class))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return calls(create("create-1", "Первое"), tool("list-1", "list_active_schedules", "{}"),
                    create("create-2", "Второе"));
        }).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new ChatResponse(List.of(new Generation(new AssistantMessage("Готово"))));
        });

        harness.runChatTurn(session.getId(), requestId);

        var created = schedules.findAll().stream()
                .filter(schedule -> schedule.getTitle().equals("Первое") || schedule.getTitle().equals("Второе"))
                .toList();
        assertThat(created).hasSize(2);
        var responses = responses(session.getId(), requestId);
        assertThat(responses).extracting(ChatMessage::getToolCallId)
                .containsExactlyInAnyOrder("create-1", "list-1", "create-2");
        for (var schedule : created) {
            String callId = schedule.getTitle().equals("Первое") ? "create-1" : "create-2";
            assertThat(schedule.getOriginSession().getId()).isEqualTo(session.getId());
            assertThat(responses.stream().filter(message -> callId.equals(message.getToolCallId())).findFirst().orElseThrow().getContent())
                    .contains("[id=" + schedule.getId() + "]").contains(schedule.getTitle());
        }
        assertThat(responses).allMatch(message -> requestId.equals(message.getRequestId()));
        messages.finishRequest(session.getId(), requestId, true, RequestStatus.succeeded.name(), null, null);
    }

    @Test
    @Order(2)
    void rejectsForeignOriginBeforeCreatingSchedule() {
        ChatSession session = session();
        User other = userRepository.save(User.builder().username("other-atomic-user").build());
        long before = schedules.count();
        String result = schedulerTools.createSchedule("Чужой диалог", "0 0 9 * * *", "Промпт", List.of(), null,
                new ToolContext(Map.of(DigestAgentTools.CTX_USER_ID, other.getId(),
                        DigestAgentTools.CTX_SESSION_ID, session.getId())));
        assertThat(result).contains("Не удалось создать расписание");
        assertThat(schedules.count()).isEqualTo(before);
    }

    @Test
    @Order(3)
    void returnsValidationErrorWithoutRollingBackOtherToolResponses() {
        ChatSession session = session();
        UUID requestId = pendingRequest(session);
        long before = schedules.count();
        when(model.call(any(Prompt.class))).thenReturn(calls(
                tool("invalid-cron", "create_schedule", """
                        {"title":"Недопустимый cron","cronExpression":"bad","promptTemplate":"Промпт"}
                        """), tool("list-2", "list_active_schedules", "{}")),
                new ChatResponse(List.of(new Generation(new AssistantMessage("Исправьте cron")))));
        harness.runChatTurn(session.getId(), requestId);
        assertThat(schedules.count()).isEqualTo(before);
        var results = responses(session.getId(), requestId);
        assertThat(results).extracting(ChatMessage::getToolCallId)
                .containsExactlyInAnyOrder("invalid-cron", "list-2");
        assertThat(results.stream().filter(message -> "invalid-cron".equals(message.getToolCallId()))
                .findFirst().orElseThrow().getContent()).contains("некорректное cron-выражение");
        messages.finishRequest(session.getId(), requestId, true, RequestStatus.succeeded.name(), null, null);
    }

    @Test
    @Order(4)
    void rollsBackScheduleWhenDatabaseRejectsToolResultBeforeCommit() {
        ChatSession session = session();
        failedSessionId = session.getId();
        failedRequestId = pendingRequest(session);
        long before = schedules.count();
        // В PostgreSQL tool_call_id имеет длину 128. INSERT результата падает после INSERT расписания.
        when(model.call(any(Prompt.class))).thenReturn(calls(create("x".repeat(129), "Откат")));
        var failure = assertThrows(DataIntegrityViolationException.class,
                () -> harness.runChatTurn(failedSessionId, failedRequestId));
        var cause = assertInstanceOf(SQLException.class, failure.getMostSpecificCause());
        assertThat(cause.getSQLState()).isEqualTo("22001"); // string_data_right_truncation

        // IDENTITY выдаёт ID при INSERT. Проверяем, что до ошибки было что откатывать.
        var inserted = ArgumentCaptor.forClass(Schedule.class);
        verify(schedules).save(inserted.capture());
        assertThat(inserted.getValue().getTitle()).isEqualTo("Откат");
        assertThat(inserted.getValue().getId()).isNotNull();
        assertThat(schedules.findById(inserted.getValue().getId())).isEmpty();
        assertThat(schedules.count()).isEqualTo(before);
        assertThat(responses(failedSessionId, failedRequestId)).isEmpty();
    }

    @Test
    @Order(5)
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void commitsScheduleAndResultBeforeNextModelCallFails() {
        ChatSession session = session();
        committedSessionId = session.getId();
        committedRequestId = pendingRequest(session);
        when(model.call(any(Prompt.class))).thenReturn(calls(create("committed", "До сбоя")))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    // Проверяем независимую видимость записей: транзакция уже завершилась.
                    var record = responses(committedSessionId, committedRequestId);
                    assertThat(record).hasSize(1);
                    committedScheduleId = schedules.findAll().stream()
                            .filter(schedule -> schedule.getTitle().equals("До сбоя")).findFirst().orElseThrow().getId();
                    assertThat(record.getFirst().getContent()).contains("[id=" + committedScheduleId + "]");
                    throw new IllegalStateException("Сбой после фиксации");
                });
        assertThatThrownBy(() -> harness.runChatTurn(committedSessionId, committedRequestId))
                .hasMessage("Сбой после фиксации");
        // Запрос намеренно остаётся running, как при аварийном завершении процесса.
    }

    @Test
    @Order(6)
    void recoversInterruptedRequestsAndOnlyCommittedScheduleAfterRestart() throws Exception {
        assertThat(responses(failedSessionId, failedRequestId)).isEmpty();
        assertThat(schedules.findAll()).noneMatch(schedule -> schedule.getTitle().equals("Откат"));
        assertThat(responses(committedSessionId, committedRequestId)).hasSize(1);
        for (var entry : Map.of(failedSessionId, failedRequestId, committedSessionId, committedRequestId).entrySet()) {
            mockMvc.perform(get("/api/sessions/" + entry.getKey() + "/requests/" + entry.getValue()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("failed"))
                    .andExpect(jsonPath("$.error.code").value("REQUEST_INTERRUPTED"));
        }
        mockMvc.perform(get("/api/schedules/" + committedScheduleId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.originSessionId").value(committedSessionId.toString()));
        mockMvc.perform(get("/api/sessions/" + committedSessionId + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[2].toolCallId").value("committed"))
                .andExpect(jsonPath("$.items[2].requestId").value(committedRequestId.toString()));
    }

    private ChatSession session() {
        return sessions.save(ChatSession.builder().user(userService.getDefaultUser()).title("Диалог").build());
    }

    private UUID pendingRequest(ChatSession session) {
        UUID request = UUID.randomUUID();
        messages.save(ChatMessage.builder().session(session).role(MessageRole.user).content("Создай подписку")
                .requestId(request).requestStatus(RequestStatus.running).done(false).build());
        return request;
    }

    private List<ChatMessage> responses(Long sessionId, UUID requestId) {
        return messages.findBySessionIdAndRequestIdOrderByCreatedAtAscIdAsc(sessionId, requestId).stream()
                .filter(message -> message.getRole() == MessageRole.tool).toList();
    }

    private static AssistantMessage.ToolCall create(String id, String title) {
        return tool(id, "create_schedule", """
                {"title":"%s","cronExpression":"0 0 9 * * *","promptTemplate":"Собери сводку"}
                """.formatted(title));
    }

    private static AssistantMessage.ToolCall tool(String id, String name, String arguments) {
        return new AssistantMessage.ToolCall(id, "function", name, arguments);
    }

    private static ChatResponse calls(AssistantMessage.ToolCall... calls) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("")
                .toolCalls(List.of(calls)).build())));
    }
}
