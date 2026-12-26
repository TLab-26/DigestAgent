package com.digest.agent.web.api;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.enums.MessageRole;
import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.domain.repository.DigestRepository;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.scheduler.ScheduleService;
import com.digest.agent.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.awaitility.Awaitility;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
class ChatHistorySequenceTests {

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
    private ScheduleService scheduleService;
    @Autowired
    private UserService userService;
    @Autowired
    private TransactionOperations transactions;
    @Autowired
    private JdbcClient jdbcClient;

    @BeforeEach
    void clean() {
        digestRepository.deleteAll();
        scheduleRepository.deleteAll();
        messageRepository.deleteAll();
        sessionRepository.deleteAll();
    }

    @Test
    void keepsPublishedSequenceWhenDigestIsOlderThanEarlierMessages() throws Exception {
        User user = userService.getDefaultUser();
        ChatSession session = createSession(user, "Диалог");
        Long scheduleId = attachSchedule(user, session);

        saveMessage(session, "Как у меня дела с задачами?");
        saveMessage(session, "У тебя три открытые задачи.");
        saveMessage(session, "Какие из них срочные?");

        Digest digest = digestRepository.save(Digest.builder()
                .user(user)
                .schedule(scheduleRepository.findByIdAndUserId(scheduleId, user.getId()).orElseThrow())
                .title("Плановая сводка")
                .content("Сводка за сегодня")
                .createdAt(Instant.now().minusSeconds(3600))
                .build());

        String url = "/api/sessions/" + session.getId() + "/messages";

        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[2].content").value("Какие из них срочные?"))
                .andExpect(jsonPath("$.items[3].kind").value("digest"))
                .andExpect(jsonPath("$.items[3].sequence").value("4"))
                .andExpect(jsonPath("$.items[3].digest.id").value(digest.getId().toString()));

        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[3].sequence").value("4"));

        mockMvc.perform(get(url).param("afterSequence", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].kind").value("digest"))
                .andExpect(jsonPath("$.items[0].sequence").value("4"))
                .andExpect(jsonPath("$.nextAfterSequence").value("4"));

        mockMvc.perform(get(url).param("afterSequence", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.nextAfterSequence").value("4"));

        mockMvc.perform(get(url).param("beforeSequence", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[2].sequence").value("3"));
    }

    @Test
    void serializesConcurrentPublicationOfDigestAndMessage() throws Exception {
        User user = userService.getDefaultUser();
        ChatSession session = createSession(user, "Диалог с гонкой");
        Long scheduleId = attachSchedule(user, session);
        for (int number = 1; number <= 3; number++) {
            saveMessage(session, "Запись " + number);
        }

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch digestInserted = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch messageStarted = new CountDownLatch(1);
        try {
            Future<?> digestFuture = executor.submit(() -> transactions.executeWithoutResult(status -> {
                digestRepository.save(Digest.builder()
                        .user(user)
                        .schedule(scheduleRepository.findByIdAndUserId(scheduleId, user.getId()).orElseThrow())
                        .title("Сводка")
                        .content("Текст сводки")
                        .build());
                digestInserted.countDown();
                await(allowCommit);
            }));
            assertTrue(digestInserted.await(5, TimeUnit.SECONDS));

            Future<?> messageFuture = executor.submit(() -> transactions.executeWithoutResult(status -> {
                messageStarted.countDown();
                messageRepository.save(ChatMessage.builder()
                        .session(session)
                        .role(MessageRole.assistant)
                        .content("Ответ агента")
                        .build());
            }));
            assertTrue(messageStarted.await(5, TimeUnit.SECONDS));
            awaitMessageWaitingForLock();
            assertFalse(messageFuture.isDone(), "сообщение не должно публиковаться до коммита сводки");

            allowCommit.countDown();
            digestFuture.get(5, TimeUnit.SECONDS);
            messageFuture.get(5, TimeUnit.SECONDS);
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
        }

        mockMvc.perform(get("/api/sessions/" + session.getId() + "/messages").param("afterSequence", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].kind").value("digest"))
                .andExpect(jsonPath("$.items[0].sequence").value("4"))
                .andExpect(jsonPath("$.items[1].content").value("Ответ агента"))
                .andExpect(jsonPath("$.items[1].sequence").value("5"));
    }

    @Test
    void messageGetsNextSequenceWhenDigestTransactionRollsBack() throws Exception {
        User user = userService.getDefaultUser();
        ChatSession session = createSession(user, "Диалог с откатом");
        Long scheduleId = attachSchedule(user, session);
        for (int number = 1; number <= 3; number++) {
            saveMessage(session, "Запись " + number);
        }

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch digestInserted = new CountDownLatch(1);
        CountDownLatch allowRollback = new CountDownLatch(1);
        CountDownLatch messageStarted = new CountDownLatch(1);
        try {
            Future<?> digestFuture = executor.submit(() -> {
                try {
                    transactions.executeWithoutResult(status -> {
                        digestRepository.save(Digest.builder()
                                .user(user)
                                .schedule(scheduleRepository.findByIdAndUserId(scheduleId, user.getId()).orElseThrow())
                                .title("Отменённая сводка")
                                .content("Текст сводки")
                                .build());
                        digestInserted.countDown();
                        await(allowRollback);
                        status.setRollbackOnly();
                    });
                } catch (RuntimeException exception) {
                    // откат ожидаем и проверяем по отсутствию записи в истории
                }
            });
            assertTrue(digestInserted.await(5, TimeUnit.SECONDS));

            Future<?> messageFuture = executor.submit(() -> transactions.executeWithoutResult(status -> {
                messageStarted.countDown();
                messageRepository.save(ChatMessage.builder()
                        .session(session)
                        .role(MessageRole.assistant)
                        .content("Ответ агента")
                        .build());
            }));
            assertTrue(messageStarted.await(5, TimeUnit.SECONDS));
            awaitMessageWaitingForLock();
            assertFalse(messageFuture.isDone(), "сообщение не должно публиковаться до отката сводки");

            allowRollback.countDown();
            digestFuture.get(5, TimeUnit.SECONDS);
            messageFuture.get(5, TimeUnit.SECONDS);
        } finally {
            allowRollback.countDown();
            executor.shutdownNow();
        }

        String url = "/api/sessions/" + session.getId() + "/messages";
        mockMvc.perform(get(url).param("afterSequence", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].kind").value("message"))
                .andExpect(jsonPath("$.items[0].content").value("Ответ агента"))
                .andExpect(jsonPath("$.items[0].sequence").value("4"))
                .andExpect(jsonPath("$.nextAfterSequence").value("4"));

        mockMvc.perform(get(url).param("afterSequence", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        assertEquals(0, digestRepository.count());
    }

    private void awaitMessageWaitingForLock() {
        Awaitility.await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> assertEquals(1, waitingInsertCount()));
    }

    private int waitingInsertCount() {
        return jdbcClient.sql("""
                        select count(*)
                        from pg_locks
                        where NOT granted
                          and locktype = 'advisory'
                        """)
                .query(Integer.class)
                .single();
    }

    private ChatSession createSession(User user, String title) {
        return sessionRepository.save(ChatSession.builder()
                .user(user)
                .title(title)
                .build());
    }

    private Long attachSchedule(User user, ChatSession session) {
        var schedule = scheduleService.createSchedule(user.getId(), "Утренняя сводка",
                "0 0 9 * * *", "Собери сводку", List.of());
        scheduleService.attachOriginSession(user.getId(), schedule.getId(), session.getId());
        return schedule.getId();
    }

    private ChatMessage saveMessage(ChatSession session, String content) {
        return messageRepository.save(ChatMessage.builder()
                .session(session)
                .role(MessageRole.user)
                .content(content)
                .build());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Не дождались сигнала");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
