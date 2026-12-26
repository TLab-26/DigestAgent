package com.digest.agent.embedding;

import com.digest.agent.config.DigestIndexConfiguration;
import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.DigestChunk;
import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.DigestChunkRepository;
import com.digest.agent.domain.repository.DigestChunkSearchImpl;
import com.digest.agent.domain.repository.DigestRepository;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.mcp.MockMcpServer;
import com.digest.agent.scheduler.SchedulerRunner;
import com.digest.agent.scheduler.SchedulerWorker;
import com.digest.agent.service.ChatService;
import com.digest.agent.service.DigestService;
import com.digest.agent.service.UserService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.AdditionalAnswers;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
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
class DigestHistoryIntegrationTests {

    private static final String BENCH_MODEL = "nvidia/nemotron-3.5-embed-1b";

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
    private DigestService digestService;
    @Autowired
    private DigestIndexService digestIndexService;
    @Autowired
    private DigestHistoryService digestHistoryService;
    @Autowired
    private DigestRepository digestRepository;
    @Autowired
    private DigestChunkRepository chunkRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private UserService userService;
    @Autowired
    private McpServerRepository mcpServerRepository;
    @Autowired
    private ScheduleRepository scheduleRepository;
    @Autowired
    private SchedulerRunner schedulerRunner;
    @Autowired
    private ChatService chatService;
    @Autowired
    private EmbeddingProviderState providerState;
    @Autowired
    private TransactionOperations transactions;
    @Autowired
    private EmbeddingText embeddingText;
    @Autowired
    private JdbcClient jdbcClient;
    @Autowired
    @Qualifier("digestIndexExecutor")
    private TaskExecutor executor;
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

    @Test
    void configuresDefaultIndexPoolWithFourThreads() {
        var pool = assertInstanceOf(ThreadPoolTaskExecutor.class, executor);
        assertEquals(4, pool.getCorePoolSize());
        assertEquals(4, pool.getMaxPoolSize());
        assertEquals(20, pool.getQueueCapacity());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "INDEX_BENCH_THREADS", matches = "1|2|4")
    void measureLiveIndexing() throws Exception {
        String apiKey = System.getenv("EMBEDDING_API_KEY");
        assertNotNull(apiKey, "EMBEDDING_API_KEY должен быть задан для живого замера");
        assertFalse(apiKey.isBlank(), "EMBEDDING_API_KEY не должен быть пустым");
        String baseUrl = System.getenv().getOrDefault("EMBEDDING_BASE_URL", "https://openrouter.ai/api/v1");
        int threads = Integer.parseInt(System.getenv("INDEX_BENCH_THREADS"));
        var client = new OpenRouterEmbeddingClient(mapper, providerState, baseUrl,
                apiKey, BENCH_MODEL);
        long elapsed = measureIndexing(client, threads);
        System.out.printf("Index benchmark threads=%d elapsedMs=%d indexed=8%n", threads, elapsed);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4})
    void indexesDigestsWithBoundedPool(int threads) throws Exception {
        var requests = new AtomicInteger();
        var inFlight = new AtomicInteger();
        var maxInFlight = new AtomicInteger();
        var concurrent = new CountDownLatch(threads);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        float[] vector = new float[2048];
        vector[0] = 1;
        byte[] response = mapper.writeValueAsBytes(Map.of("model", BENCH_MODEL,
                "data", List.of(Map.of("index", 0, "embedding", vector))));
        server.createContext("/api/v1/embeddings", exchange -> {
            int active = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(active, Math::max);
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                requests.incrementAndGet();
                concurrent.countDown();
                try {
                    concurrent.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            } finally {
                inFlight.decrementAndGet();
            }
        });
        try (var handlers = Executors.newFixedThreadPool(8)) {
            server.setExecutor(handlers);
            server.start();
            try {
                var client = new OpenRouterEmbeddingClient(mapper, providerState,
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1", "test-key", BENCH_MODEL);
                measureIndexing(client, threads);
                assertEquals(8, requests.get());
                assertEquals(threads, maxInFlight.get());
            } finally {
                server.stop(0);
            }
        }
    }

    private long measureIndexing(OpenRouterEmbeddingClient embeddingClient, int threads) throws Exception {
        var indexer = new DigestIndexService(digestRepository, chunkRepository, transactions,
                embeddingClient, embeddingText, 60_000);
        User owner = user();
        var ids = IntStream.rangeClosed(1, 8).mapToObj(i -> digestService.save(owner, null, "Aurora " + i,
                "Сборка Aurora " + i + " прошла проверку. Выпуск запланирован на " + i + " декабря.").getId())
                .toList();
        var pool = new DigestIndexConfiguration().digestIndexExecutor(threads, threads, 20);
        pool.initialize();
        try {
            var runner = new DigestIndexWorker(indexer, digestRepository, embeddingClient, pool, 20);
            long start = System.nanoTime();
            for (Long id : ids) {
                assertTrue(runner.submit(id, owner.getId()));
            }
            pool.getThreadPoolExecutor().shutdown();
            assertTrue(pool.getThreadPoolExecutor().awaitTermination(210, TimeUnit.SECONDS));
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            long indexed = digestRepository.findAllById(ids).stream()
                    .filter(digest -> digest.getIndexedContentHash() != null).count();
            assertEquals(ids.size(), indexed);
            return elapsed;
        } finally {
            pool.destroy();
        }
    }

    @Test
    void failedGenerationIsDeferredUntilRetryTime() {
        var scheduler = new SchedulerWorker(schedulerRunner, Runnable::run, scheduleRepository);
        when(chatModel.call(any(Prompt.class))).thenThrow(new IllegalStateException("Generation failed"));

        for (Instant initialDue : new Instant[] {Instant.EPOCH, null}) {
            var schedule = scheduleRepository.save(Schedule.builder().user(user()).title("Retry")
                    .cronExpression("0 0 9 * * *").promptTemplate("Retry")
                    .createdAt(Instant.EPOCH).nextRunAt(initialDue).build());
            Long id = schedule.getId();
            Instant beforeFailure = Instant.now();
            scheduler.submit(id);
            Instant afterFailure = Instant.now();

            var failed = scheduleRepository.findById(id).orElseThrow();
            assertNull(failed.getLastRunAt());
            assertEquals(initialDue, failed.getNextRunAt());
            Instant retryAt = failed.getLockedUntil();
            assertNotNull(retryAt);
            assertFalse(retryAt.isBefore(beforeFailure.plusSeconds(300).minusMillis(1)));
            assertFalse(retryAt.isAfter(afterFailure.plusSeconds(300).plusMillis(1)));
            assertFalse(scheduleRepository.findDueIds(retryAt.minusMillis(1), 0, Limit.unlimited()).contains(id));
            assertTrue(scheduleRepository.findDueIds(retryAt, 0, Limit.unlimited()).contains(id));

            var nextOccurrence = retryAt.plusSeconds(3600);
            failed.setNextRunAt(nextOccurrence);
            failed.setLockedUntil(null);
            scheduleRepository.saveAndFlush(failed);
            scheduleRepository.deferFailedRun(id, initialDue, retryAt, nextOccurrence);
            assertNull(scheduleRepository.findById(id).orElseThrow().getLockedUntil());
        }
        verify(chatModel, times(2)).call(any(Prompt.class));
    }

    @Test
    void enqueuesOnlyAfterCommitAndNeverAfterRollback() {
        User user = user();
        Long id = transactions.execute(status -> {
            var digest = digestService.save(user, null, "Сводка", "Обновление");
            verifyNoInteractions(worker);
            return digest.getId();
        });
        verify(worker).submit(id, user.getId());
        clearInvocations(worker);

        Long rolledBack = transactions.execute(status -> {
            Long digestId = digestService.save(user, null, "Откат", "Текст").getId();
            status.setRollbackOnly();
            return digestId;
        });
        verifyNoInteractions(worker);
        assertFalse(digestRepository.existsById(rolledBack));
    }

    @Test
    void preservesSavedDigestWhenSubmissionFailsAfterCommit() {
        User user = user();
        when(worker.submit(anyLong(), eq(user.getId()))).thenThrow(new IllegalStateException());
        Digest saved = digestService.save(user, null, "Сводка", "Останется в истории");
        assertTrue(digestRepository.findPendingIndex(0, Long.MAX_VALUE, Instant.now(), 200).stream()
                .anyMatch(candidate -> candidate.getDigestId().equals(saved.getId())));
    }

    @Test
    void resumesOnlyMissingChunksKeepsPartialUntilCompleteAndIgnoresBlankDigests() {
        User user = user();
        Digest blank = digestService.save(user, null, "Пустая", " \n\t");
        when(client.embed(argThat(input -> input != null && input.getFirst().startsWith("query: "))))
                .thenReturn(List.of(vector(1, 0)));
        digestIndexService.index(blank.getId(), user.getId());
        assertEquals(HistoryResponse.Status.OK, search(user).status());
        assertTrue(search(user).matches().isEmpty());

        String longContent = IntStream.range(0, 550)
                .mapToObj(number -> "Обновление " + number + ": релиз Aurora перенесли, причину уточняет команда.")
                .collect(Collectors.joining("\n"));
        Digest digest = digestService.save(user, null, "Длинная", longContent);
        assertTrue(digestRepository.findPendingIndex(0, Long.MAX_VALUE, Instant.now(), 200).stream()
                .anyMatch(candidate -> candidate.getDigestId().equals(digest.getId())
                        && candidate.getUserId().equals(user.getId())));
        AtomicInteger passages = new AtomicInteger();
        List<List<String>> sentBatches = new ArrayList<>();
        when(client.embed(argThat(input -> input != null && input.getFirst().startsWith("passage: "))))
                .thenAnswer(call -> {
                    sentBatches.add(call.getArgument(0));
                    if (passages.incrementAndGet() == 2) {
                        throw new EmbeddingOperationException(EmbeddingOperationException.Code.EMBEDDING_UNAVAILABLE,
                                "HTTP_429", true, true, null);
                    }
                    return vectors(call.getArgument(0));
                });
        assertThrows(EmbeddingOperationException.class, () -> digestIndexService.index(digest.getId(), user.getId()));
        var indices = chunkRepository.findChunkIndices(digest.getId(), user.getId());
        assertFalse(indices.isEmpty());
        assertNull(digestRepository.findById(digest.getId()).orElseThrow().getIndexedContentHash());
        assertEquals(HistoryResponse.Status.PARTIAL, search(user).status());
        assertTrue(search(user).matches().isEmpty());

        var restartedIndexer = new DigestIndexService(digestRepository, chunkRepository, transactions, client,
                embeddingText, 60_000);
        restartedIndexer.index(digest.getId(), user.getId());
        assertEquals(sentBatches.get(1), sentBatches.get(2));
        assertTrue(sentBatches.subList(2, sentBatches.size()).stream()
                .flatMap(List::stream).noneMatch(sentBatches.getFirst()::contains));
        assertNotNull(digestRepository.findById(digest.getId()).orElseThrow().getIndexedContentHash());
        assertTrue(chunkRepository.findChunkIndices(digest.getId(), user.getId()).size() > indices.size());
        assertEquals(HistoryResponse.Status.OK, search(user).status());
        assertTrue(search(user).matches().stream().allMatch(match -> match.digestId().equals(digest.getId())));

        int calls = passages.get();
        digestIndexService.index(digest.getId(), user.getId());
        assertEquals(calls, passages.get());
    }

    @Test
    void concurrentTextEditDiscardsOldResponseAndClearsBlockedIndex() {
        User user = user();
        Digest digest = digestService.save(user, null, "Исходная", "Релиз Aurora отложен.");
        AtomicBoolean edited = new AtomicBoolean();
        when(client.embed(anyList())).thenAnswer(call -> {
            if (edited.compareAndSet(false, true)) {
                digestService.update(digest.getId(), user.getId(), "Обновлённая", "Релиз Aurora состоялся.");
            }
            return vectors(call.getArgument(0));
        });
        digestIndexService.index(digest.getId(), user.getId());
        assertTrue(chunkRepository.findChunkIndices(digest.getId(), user.getId()).isEmpty());
        assertNull(digestRepository.findById(digest.getId()).orElseThrow().getIndexedContentHash());

        when(client.embed(anyList())).thenThrow(new EmbeddingOperationException(
                EmbeddingOperationException.Code.EMBEDDING_UNAVAILABLE, "HTTP_413", false, false, null));
        assertThrows(EmbeddingOperationException.class, () -> digestIndexService.index(digest.getId(), user.getId()));
        assertEquals("HTTP_413", digestRepository.findById(digest.getId()).orElseThrow().getIndexErrorCode());

        digestService.update(digest.getId(), user.getId(), "Новая версия", "Релиз Aurora состоялся 25 ноября.");
        doAnswer(call -> vectors(call.getArgument(0))).when(client).embed(anyList());
        digestIndexService.index(digest.getId(), user.getId());
        var indexed = digestRepository.findById(digest.getId()).orElseThrow();
        assertEquals(OpenRouterEmbeddingClient.hash(indexed.getContent()), indexed.getIndexedContentHash());
        assertNull(indexed.getIndexErrorCode());
        assertEquals(List.of(0), chunkRepository.findChunkIndices(digest.getId(), user.getId()));
    }

    @Test
    void filtersOwnerPeriodAndScoreBeforeDeterministicTopFive() {
        User user = user();
        User other = user();
        Instant from = Instant.parse("2026-11-24T00:00:00Z");
        Instant until = Instant.parse("2026-11-25T00:00:00Z");
        Digest expected = indexed(user, from);
        Digest outside = indexed(user, until);
        Digest foreign = indexed(other, from);
        chunk(outside, 0, vector(1, 0));
        chunk(foreign, 0, vector(1, 0));
        for (int i = 5; i >= 0; i--) {
            chunk(expected, i, vector(0.95f, 0.3122499f));
        }
        chunk(expected, 6, vector(0, 1));
        var result = chunkRepository.search(user.getId(), from, until, vectorLiteral(vector(1, 0)));
        assertFalse(result.partial());
        assertEquals(List.of(0, 1, 2, 3, 4), result.matches().stream()
                .map(match -> match.chunkIndex()).toList());
        assertTrue(result.matches().stream().allMatch(match -> match.digestId().equals(expected.getId())));
    }

    @Test
    void defaultThresholdIncludesDemoScoreAndConfiguredThresholdCanExcludeIt() {
        User user = user();
        Digest digest = indexed(user, Instant.now());
        chunk(digest, 0, vector(0.77f, 0.6380439f));
        String query = vectorLiteral(vector(1, 0));
        assertEquals(digest.getId(), chunkRepository.search(user.getId(), null, null, query)
                .matches().getFirst().digestId());
        assertTrue(new DigestChunkSearchImpl(jdbcClient, 0.90)
                .search(user.getId(), null, null, query).matches().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new DigestChunkSearchImpl(jdbcClient, Double.NaN));
    }

    @Test
    void indexesSavedDigestsAndSearchesWithTheHttpEmbeddingClient() throws Exception {
        String model = "nvidia/nemotron-3.5-embed-1b:free";
        String releaseDate = "Релиз Aurora перенесли. Новая дата релиза Aurora – 25 ноября.";
        String reason = "Релиз Aurora перенесли. Причина переноса релиза Aurora – сбой сборки в CI.";
        String unrelated = "Резервное копирование базы данных завершено. Тестовый стенд использует PostgreSQL 17.";
        String question = "Когда выйдет Aurora и что задержало релиз?";
        var inputs = new java.util.concurrent.ConcurrentLinkedQueue<String>();
        var representations = Map.of(
                "passage: " + releaseDate, vector(0.6889f, (float) Math.sqrt(1 - 0.6889 * 0.6889)),
                "passage: " + reason, vector(0.6515f, (float) Math.sqrt(1 - 0.6515 * 0.6515)),
                "passage: " + unrelated, vector(0.1422f, (float) Math.sqrt(1 - 0.1422 * 0.1422)),
                "query: " + question, vector(1, 0));
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/embeddings", exchange -> {
            try (exchange) {
                var request = mapper.readTree(exchange.getRequestBody());
                assertEquals(model, request.path("model").asString());
                var data = new ArrayList<Map<String, Object>>();
                for (var item : request.path("input")) {
                    String input = item.asString();
                    inputs.add(input);
                    float[] embedding = java.util.Arrays.copyOf(representations.get(input), 2048);
                    data.add(Map.of("index", data.size(), "embedding", embedding));
                }
                byte[] body = mapper.writeValueAsString(Map.of("model", model,
                        "data", data)).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var httpClient = new OpenRouterEmbeddingClient(mapper, providerState,
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1",
                    "test-key", model);
            var indexer = new DigestIndexService(digestRepository, chunkRepository, transactions,
                    httpClient, embeddingText, 60_000);
            var history = new DigestHistoryService(httpClient, embeddingText, chunkRepository);
            User owner = user();
            Digest first = digestService.save(owner, null, "Дата", releaseDate);
            Digest second = digestService.save(owner, null, "Причина", reason);
            Digest otherTopic = digestService.save(owner, null, "База данных", unrelated);
            for (Digest digest : List.of(first, second, otherTopic)) {
                assertNull(digestRepository.findById(digest.getId()).orElseThrow().getIndexedContentHash());
                indexer.index(digest.getId(), owner.getId());
                assertEquals(OpenRouterEmbeddingClient.hash(digest.getContent()),
                        digestRepository.findById(digest.getId()).orElseThrow().getIndexedContentHash());
                assertEquals(List.of(0), chunkRepository.findChunkIndices(digest.getId(), owner.getId()));
            }
            var result = history.search(owner.getId(), ZoneId.of("Europe/Samara"), question, null, null);
            assertEquals(HistoryResponse.Status.OK, result.status());
            assertEquals(List.of(first.getId(), second.getId()),
                    result.matches().stream().map(HistoryResponse.Match::digestId).toList());
            assertEquals(List.of(releaseDate, reason), result.matches().stream()
                    .map(HistoryResponse.Match::text).toList());
            assertEquals(0.6889, result.matches().get(0).score(), 1e-6);
            assertEquals(0.6515, result.matches().get(1).score(), 1e-6);
            assertEquals(List.of("passage: " + releaseDate, "passage: " + reason, "passage: " + unrelated,
                    "query: " + question), List.copyOf(inputs));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void convertsDateBoundsFromTheOwnersTimezone() {
        User user = user();
        Digest expected = indexed(user, Instant.parse("2026-11-23T20:00:00Z"));
        Digest afterWindow = indexed(user, Instant.parse("2026-11-24T20:00:00Z"));
        chunk(expected, 0, vector(1, 0));
        chunk(afterWindow, 0, vector(1, 0));
        when(client.embed(List.of("query: релиз"))).thenReturn(List.of(vector(1, 0)));

        var start = LocalDate.of(2026, 11, 24);
        var result = digestHistoryService.search(user.getId(), ZoneId.of("Europe/Samara"), "релиз",
                start, start.plusDays(1));
        assertEquals(List.of(expected.getId()), result.matches().stream()
                .map(HistoryResponse.Match::digestId).toList());
    }

    @Test
    void boundsSearchTimeWhenAnotherTransactionHoldsTheTable() throws Exception {
        try (var connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SET LOCAL idle_in_transaction_session_timeout = '10s'");
            statement.execute("LOCK TABLE digest_chunks IN ACCESS EXCLUSIVE MODE");
            var failure = assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> chunkRepository.search(1L, null, null, DigestChunk.toVectorLiteral(vector(1, 0))));
            var cause = assertInstanceOf(SQLException.class, failure.getMostSpecificCause());
            assertEquals("57014", cause.getSQLState());
            connection.rollback();
        }
    }

    @Test
    void resumesAfterProviderRecoveryWithoutEditingDigest() {
        var owner = user();
        var digest = digestService.save(owner, null, "Дата", "Релиз завтра");
        var failure = new EmbeddingOperationException(
                EmbeddingOperationException.Code.EMBEDDING_UNAVAILABLE, "HTTP_402", false, true, null);
        when(client.embed(anyList())).thenThrow(failure).thenAnswer(call -> vectors(call.getArgument(0)));
        assertSame(failure, assertThrows(EmbeddingOperationException.class,
                () -> digestIndexService.index(digest.getId(), owner.getId())));
        assertNull(digestRepository.findById(digest.getId()).orElseThrow().getIndexErrorCode());
        digestIndexService.index(digest.getId(), owner.getId());
        assertNotNull(digestRepository.findById(digest.getId()).orElseThrow().getIndexedContentHash());
    }

    @Test
    void keepsEmbeddingFailureIfRecordingItsStateFails() {
        var owner = user();
        var digest = digestService.save(owner, null, "Дата", "Релиз завтра");
        var storage = new DataAccessResourceFailureException("test");
        var failingRepository = mock(DigestRepository.class, AdditionalAnswers.delegatesTo(digestRepository));
        doThrow(storage).when(failingRepository).findForUpdate(digest.getId(), owner.getId());
        var indexer = new DigestIndexService(failingRepository, chunkRepository, transactions, client, embeddingText, 1000);
        var failure = new EmbeddingOperationException(
                EmbeddingOperationException.Code.EMBEDDING_UNAVAILABLE, "HTTP_413", false, false, null);
        when(client.embed(anyList())).thenThrow(failure);
        assertSame(failure, assertThrows(EmbeddingOperationException.class,
                () -> indexer.index(digest.getId(), owner.getId())));
        assertArrayEquals(new Throwable[]{storage}, failure.getSuppressed());
    }

    @Test
    void persistsRetryTimeForTemporaryDigestFailure() {
        User user = user();
        Digest saved = digestService.save(user, null, "Сводка", "Данные");
        when(client.embed(anyList())).thenThrow(new EmbeddingOperationException(
                EmbeddingOperationException.Code.EMBEDDING_UNAVAILABLE, "HTTP_503", true, false, null));
        assertThrows(EmbeddingOperationException.class, () -> digestIndexService.index(saved.getId(), user.getId()));
        Instant retryAt = digestRepository.findById(saved.getId()).orElseThrow().getIndexRetryAfter();
        assertTrue(retryAt.isAfter(Instant.now()));
        assertTrue(digestRepository.findPendingIndex(saved.getId() - 1, Long.MAX_VALUE, Instant.now(), 1).stream()
                .noneMatch(candidate -> candidate.getDigestId().equals(saved.getId())));
        assertEquals(saved.getId(), digestRepository.findPendingIndex(saved.getId() - 1, Long.MAX_VALUE, retryAt, 1)
                .getFirst().getDigestId());
    }

    @Test
    void mergesProviderPausesAndKeepsKeyBlockedInBothOrders() {
        for (boolean blockFirst : List.of(true, false)) {
            String config = OpenRouterEmbeddingClient.hash(UUID.randomUUID().toString());
            Instant later = Instant.parse("2026-11-24T13:00:00Z");
            if (blockFirst) {
                providerState.blockKey(config);
            }
            providerState.pause(config, later);
            providerState.pause(config, later.minusSeconds(600));
            if (!blockFirst) {
                providerState.blockKey(config);
            }
            assertEquals(later, providerState.find(config).pauseUntil());
            assertTrue(providerState.find(config).keyBlocked());
        }
    }

    @Test
    void indexesScheduledAndOneTimeDigestsFromMcpAndAnswersWithReferencesThroughHarness() throws Exception {
        User user = userService.getDefaultUser();
        try (var server = new MockMcpServer(0)) {
            var indexing = new CountDownLatch(2);
            when(client.isAvailable()).thenReturn(true);
            var realWorker = new DigestIndexWorker(digestIndexService, digestRepository, client,
                    task -> executor.execute(() -> {
                        try {
                            task.run();
                        } finally {
                            indexing.countDown();
                        }
                    }), 20);
            when(worker.submit(anyLong(), anyLong())).thenAnswer(call ->
                    realWorker.submit(call.getArgument(0), call.getArgument(1)));
            when(client.embed(anyList())).thenAnswer(call -> vectors(call.getArgument(0)));
            McpServer source = mcpServerRepository.save(McpServer.builder().user(user).name("Релизы Aurora")
                    .url(server.endpoint().toString()).build());
            Schedule schedule = scheduleRepository.save(Schedule.builder().user(user).title("Релизы Aurora")
                    .cronExpression("0 0 9 * * *").promptTemplate("На какую дату перенесли релиз Aurora?")
                    .mcpServers(Set.of(source)).nextRunAt(Instant.now().minusSeconds(60)).build());

            String reason = "Причина переноса релиза Aurora: сбой сборки в CI.";
            when(chatModel.call(any(Prompt.class))).thenAnswer(call -> {
                Prompt prompt = call.getArgument(0);
                var toolResponse = prompt.getInstructions().stream().filter(ToolResponseMessage.class::isInstance)
                        .map(ToolResponseMessage.class::cast).reduce((first, last) -> last);
                String question = prompt.getInstructions().stream()
                        .filter(UserMessage.class::isInstance)
                        .map(message -> message.getText()).reduce((first, last) -> last).orElseThrow();
                if (toolResponse.isPresent()) {
                    var reply = toolResponse.get().getResponses().getFirst();
                    assertEquals("search_digest_history", reply.name());
                    return historyAnswer(reply.responseData());
                }
                if (question.startsWith("Какова")) {
                    return toolCall("search_digest_history", "{\"query\":\"Перенос релиза Aurora\"}");
                }
                if (question.startsWith("Собери")) {
                    return toolCall("create_one_time_digest", """
                            {"title":"Причина переноса","prompt":"Почему перенесли релиз Aurora?",
                             "mcpServerIds":[%d],"lastHours":72}
                            """.formatted(source.getId()));
                }
                assertTrue(question.contains("DEMO-1: текущий статус Open"));
                return answer(question.startsWith("Почему") ? reason : "Релиз Aurora перенесли на 25 ноября.");
            });
            schedulerRunner.run(schedule.getId());
            var before = scheduleRepository.findById(schedule.getId()).orElseThrow();
            var session = chatService.createSession("Разовая сводка");
            var oneTime = chatService.sendMessage(session.getId(),
                    "Собери сводку о причинах переноса Aurora за последние три дня");
            assertTrue(indexing.await(10, TimeUnit.SECONDS));
            doReturn(true).when(worker).submit(anyLong(), anyLong());

            var schedules = scheduleRepository.findByUserIdAndDeletedAtIsNullOrderByNextRunAtAscIdAsc(user.getId());
            assertEquals(1, schedules.size());
            assertEquals(before.getId(), schedules.getFirst().getId());
            assertEquals(before.getNextRunAt(), schedules.getFirst().getNextRunAt());
            assertEquals(before.getLastRunAt(), schedules.getFirst().getLastRunAt());
            var digests = digestRepository.findAll().stream().filter(d -> d.getUser().getId().equals(user.getId()))
                    .toList();
            assertEquals(2, digests.size());
            assertTrue(digests.stream().allMatch(digest -> digest.getIndexedContentHash() != null));
            var saved = digests.stream().filter(d -> d.getSchedule() == null).findFirst().orElseThrow();
            assertEquals(reason, saved.getContent());
            assertEquals(reason + "\n\n[Открыть сводку](/digests/" + saved.getId() + ")", oneTime.getContent());
            mvc.perform(get("/api/digests"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value(saved.getId().toString()))
                    .andExpect(jsonPath("$.items[0].title").value("Причина переноса"))
                    .andExpect(jsonPath("$.items[0].scheduleId").isEmpty());
            mvc.perform(get("/api/digests/" + saved.getId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").value(reason));

            var historySession = chatService.createSession("История");
            var reply = chatService.sendMessage(historySession.getId(), "Какова история переноса релиза Aurora?");
            assertTrue(reply.getContent().contains("25 ноября"));
            assertTrue(reply.getContent().contains("сбой сборки в CI"));
            assertTrue(chatService.getMessages(historySession.getId()).stream()
                    .anyMatch(message -> reply.getId().equals(message.getId())));
            var links = java.util.regex.Pattern.compile("\\]\\((/digests/\\d+)\\)").matcher(reply.getContent());
            var contentsByLink = digests.stream().collect(Collectors.toMap(
                    digest -> "/digests/" + digest.getId(), Digest::getContent));
            var checkedLinks = new ArrayList<String>();
            while (links.find()) {
                String path = links.group(1);
                assertTrue(contentsByLink.containsKey(path), "Неизвестная ссылка в ответе: " + path);
                Long digestId = Long.valueOf(path.substring(path.lastIndexOf('/') + 1));
                assertEquals(contentsByLink.get(path),
                        digestService.find(digestId, user.getId()).orElseThrow().getContent());
                mvc.perform(get(path)).andExpect(status().isNotFound());
                checkedLinks.add(path);
            }
            assertEquals(2, checkedLinks.size());
            var otherDigest = digestService.save(user(), null, "Другая сводка", "Другие данные");
            assertTrue(digestService.find(otherDigest.getId(), user.getId()).isEmpty());
        }
    }

    @Test
    void scopesDigestHistorySearchToScheduleWhenScheduleIdProvided() {
        User owner = user();
        Schedule scheduleA = scheduleRepository.save(Schedule.builder().user(owner).title("Подписка A")
                .cronExpression("0 0 9 * * *").promptTemplate("A").build());
        Schedule scheduleB = scheduleRepository.save(Schedule.builder().user(owner).title("Подписка B")
                .cronExpression("0 0 9 * * *").promptTemplate("B").build());

        Digest digestA = digestRepository.save(Digest.builder().user(owner).schedule(scheduleA)
                .title("Выпуск A").content("Факт A").indexedContentHash(OpenRouterEmbeddingClient.hash("Факт A")).build());
        Digest digestB = digestRepository.save(Digest.builder().user(owner).schedule(scheduleB)
                .title("Выпуск B").content("Факт B").indexedContentHash(OpenRouterEmbeddingClient.hash("Факт B")).build());
        Digest oneOff = digestRepository.save(Digest.builder().user(owner).schedule(null)
                .title("Разовая").content("Факт R").indexedContentHash(OpenRouterEmbeddingClient.hash("Факт R")).build());
        digestRepository.save(Digest.builder().user(owner).schedule(scheduleB)
                .title("Не проиндексирован B").content("Черновик B").build());

        chunk(digestA, 0, vector(1, 0));
        chunk(digestB, 0, vector(1, 0));
        chunk(oneOff, 0, vector(1, 0));

        var scoped = chunkRepository.search(owner.getId(), null, null, vectorLiteral(vector(1, 0)), scheduleA.getId());
        assertFalse(scoped.partial());
        assertEquals(List.of(digestA.getId()), scoped.matches().stream().map(m -> m.digestId()).toList());

        var unscoped = chunkRepository.search(owner.getId(), null, null, vectorLiteral(vector(1, 0)), null);
        assertTrue(unscoped.partial());
        assertEquals(3, unscoped.matches().size());
    }

    @Test
    void scheduledDigestUsesConfiguredSevenDayPeriodAndBothMcpAndRagTools() throws Exception {
        User owner = user();
        try (var serverA = new MockMcpServer(0);
             var serverB = new MockMcpServer(0)) {
            McpServer sourceA = mcpServerRepository.save(McpServer.builder().user(owner).name("Jira")
                    .url(serverA.endpoint().toString()).build());
            McpServer sourceB = mcpServerRepository.save(McpServer.builder().user(owner).name("News")
                    .url(serverB.endpoint().toString()).build());

            Schedule target = scheduleRepository.save(Schedule.builder().user(owner).title("Ежедневная за неделю")
                    .cronExpression("0 0 9 * * *").periodHours(168)
                    .promptTemplate("Собери изменения за неделю без повторов")
                    .mcpServers(Set.of(sourceA, sourceB))
                    .nextRunAt(Instant.now().minusSeconds(60)).build());
            Schedule other = scheduleRepository.save(Schedule.builder().user(owner).title("Чужая подписка")
                    .cronExpression("0 0 9 * * *").promptTemplate("Другое").build());

            Digest previousTarget = digestRepository.save(Digest.builder().user(owner).schedule(target)
                    .title("Прошлый выпуск").content("Прошлая сводка по DEMO-1")
                    .indexedContentHash(OpenRouterEmbeddingClient.hash("Прошлая сводка по DEMO-1")).build());
            Digest otherDigest = digestRepository.save(Digest.builder().user(owner).schedule(other)
                    .title("Чужой выпуск").content("Секретный факт другой подписки")
                    .indexedContentHash(OpenRouterEmbeddingClient.hash("Секретный факт другой подписки")).build());
            var previousChunk = DigestChunk.builder().digest(previousTarget).user(owner).chunkIndex(0)
                    .chunkText("Ранее DEMO-1 была в статусе Open").build();
            previousChunk.setEmbeddingFromFloats(vector(1, 0));
            chunkRepository.save(previousChunk);
            var otherChunk = DigestChunk.builder().digest(otherDigest).user(owner).chunkIndex(0)
                    .chunkText("Чужой факт другой подписки").build();
            otherChunk.setEmbeddingFromFloats(vector(1, 0));
            chunkRepository.save(otherChunk);

            when(client.embed(argThat(input -> input != null && input.getFirst().startsWith("query: "))))
                    .thenReturn(List.of(vector(1, 0)));
            when(chatModel.call(any(Prompt.class))).thenAnswer(call -> {
                Prompt prompt = call.getArgument(0);
                var toolResponse = prompt.getInstructions().stream()
                        .filter(ToolResponseMessage.class::isInstance)
                        .map(ToolResponseMessage.class::cast)
                        .reduce((first, last) -> last);
                if (toolResponse.isPresent()) {
                    var responses = toolResponse.get().getResponses();
                    assertEquals(2, responses.size());
                    String mcpReply = responses.stream().filter(r -> "list_updates".equals(r.name()))
                            .findFirst().orElseThrow().responseData();
                    String ragReply = responses.stream().filter(r -> "search_digest_history".equals(r.name()))
                            .findFirst().orElseThrow().responseData();
                    assertTrue(mcpReply.contains("DEMO-1: текущий статус Open"));
                    assertTrue(ragReply.contains("Ранее DEMO-1 была в статусе Open"));
                    assertFalse(ragReply.contains("Чужой факт другой подписки"));
                    return answer("Итог: DEMO-1 (из MCP) и ранее была Open (из RAG).");
                }
                var userText = prompt.getInstructions().stream()
                        .filter(UserMessage.class::isInstance)
                        .map(message -> message.getText())
                        .reduce((first, last) -> last).orElseThrow();
                assertTrue(userText.contains("DEMO-1: текущий статус Open"));
                return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                        .toolCalls(List.of(
                                new AssistantMessage.ToolCall("call-mcp", "function", "list_updates",
                                        "{\"from\":\"2026-12-01T00:00:00Z\",\"to\":\"2026-12-08T00:00:00Z\"}"),
                                new AssistantMessage.ToolCall("call-rag", "function", "search_digest_history",
                                        "{\"query\":\"DEMO-1\"}")
                        )).build())));
            });

            schedulerRunner.run(target.getId());

            for (MockMcpServer server : List.of(serverA, serverB)) {
                var calls = server.listUpdatesCalls();
                assertEquals(2, calls.size(), "Ожидался начальный опрос и дополнительный вызов инструмента модели");
                var initial = calls.getFirst();
                var duration = java.time.Duration.between(
                        Instant.parse(initial.get("from")), Instant.parse(initial.get("to")));
                assertEquals(java.time.Duration.ofDays(7), duration);
            }

            var savedDigests = digestRepository.findAll().stream()
                    .filter(d -> d.getSchedule() != null && target.getId().equals(d.getSchedule().getId())
                            && !previousTarget.getId().equals(d.getId()))
                    .toList();
            assertEquals(1, savedDigests.size());
            String content = savedDigests.getFirst().getContent();
            assertTrue(content.contains("из MCP"));
            assertTrue(content.contains("из RAG"));
        }
    }

    @Test
    void scheduledDigestEnforcesSearchTimeoutAndSavesDigestWhenHistorySearchFails() throws Exception {
        User owner = user();
        try (var server = new MockMcpServer(0)) {
            McpServer source = mcpServerRepository.save(McpServer.builder().user(owner).name("Jira")
                    .url(server.endpoint().toString()).build());
            Schedule target = scheduleRepository.save(Schedule.builder().user(owner).title("Устойчивый запуск")
                    .cronExpression("0 0 9 * * *").periodHours(24)
                    .promptTemplate("Собери изменения по DEMO-1")
                    .mcpServers(Set.of(source))
                    .nextRunAt(Instant.now().minusSeconds(60)).build());
            Digest previous = digestRepository.save(Digest.builder().user(owner).schedule(target)
                    .title("Прошлый выпуск").content("Старая сводка")
                    .indexedContentHash(OpenRouterEmbeddingClient.hash("Старая сводка")).build());
            var previousChunk = DigestChunk.builder().digest(previous).user(owner).chunkIndex(0)
                    .chunkText("Ранее DEMO-1 была Open").build();
            previousChunk.setEmbeddingFromFloats(vector(1, 0));
            chunkRepository.save(previousChunk);

            when(client.embed(argThat(input -> input != null && input.getFirst().startsWith("query: "))))
                    .thenReturn(List.of(vector(1, 0)));
            when(chatModel.call(any(Prompt.class))).thenAnswer(call -> {
                Prompt prompt = call.getArgument(0);
                var toolResponse = prompt.getInstructions().stream()
                        .filter(ToolResponseMessage.class::isInstance)
                        .map(ToolResponseMessage.class::cast)
                        .reduce((first, last) -> last);
                if (toolResponse.isPresent()) {
                    var reply = toolResponse.get().getResponses().getFirst();
                    assertEquals("search_digest_history", reply.name());
                    JsonNode body = mapper.readTree(reply.responseData());
                    assertEquals("error", body.path("status").asString());
                    assertEquals("STORAGE_ERROR", body.path("code").asString());
                    return answer("Сводка по MCP без истории.");
                }
                return toolCall("search_digest_history", "{\"query\":\"DEMO-1\"}");
            });

            long elapsedMillis;
            try (var connection = DriverManager.getConnection(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                 var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                try {
                    statement.execute("SET LOCAL idle_in_transaction_session_timeout = '10s'");
                    statement.execute("LOCK TABLE digest_chunks IN ACCESS EXCLUSIVE MODE");
                    long started = System.nanoTime();
                    schedulerRunner.run(target.getId());
                    elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                } finally {
                    connection.rollback();
                }
            }

            assertTrue(elapsedMillis < 7_000,
                    "Ожидался таймаут поиска ~3с вместо ожидания блокировки, прошло " + elapsedMillis + " мс");
            var savedDigests = digestRepository.findAll().stream()
                    .filter(d -> d.getSchedule() != null && target.getId().equals(d.getSchedule().getId())
                            && !previous.getId().equals(d.getId()))
                    .toList();
            assertEquals(1, savedDigests.size());
            assertEquals("Сводка по MCP без истории.", savedDigests.getFirst().getContent());
            assertNotNull(scheduleRepository.findById(target.getId()).orElseThrow().getLastRunAt());
        }
    }

    private ChatResponse historyAnswer(String body) {
        JsonNode result = mapper.readTree(body);
        assertEquals("ok", result.path("status").asString());
        assertEquals(2, result.path("matches").size());
        var answer = new StringBuilder();
        for (var match : result.path("matches")) {
            assertTrue(match.path("createdAt").isString());
            Instant.parse(match.path("createdAt").asString());
            answer.append(match.path("text").asString()).append(" [")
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

    private HistoryResponse.Result search(User user) {
        return digestHistoryService.search(user.getId(), ZoneId.of("UTC"), "релиз Aurora", null, null);
    }

    private User user() {
        return userRepository.save(User.builder().username("user-" + UUID.randomUUID()).timezone("UTC").build());
    }

    private Digest indexed(User user, Instant createdAt) {
        return digestRepository.save(Digest.builder().user(user).createdAt(createdAt).title("Сводка").content("Текст")
                .indexedContentHash(OpenRouterEmbeddingClient.hash("Текст")).build());
    }

    private void chunk(Digest digest, int index, float[] embedding) {
        var chunk = DigestChunk.builder().digest(digest).user(digest.getUser()).chunkIndex(index)
                .chunkText("Фрагмент " + index).build();
        chunk.setEmbeddingFromFloats(embedding);
        chunkRepository.save(chunk);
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

    private String vectorLiteral(float[] vector) {
        var chunk = new DigestChunk();
        chunk.setEmbeddingFromFloats(vector);
        return chunk.getEmbedding();
    }
}
