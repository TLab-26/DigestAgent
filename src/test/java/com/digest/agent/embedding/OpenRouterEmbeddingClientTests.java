package com.digest.agent.embedding;

import com.digest.agent.domain.exception.EmbeddingOperationException.Code;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OpenRouterEmbeddingClientTests {
    private static final String TEST_MODEL_ID = "nvidia/nemotron-3.5-embed-1b";
    private static final String REQUEST_MODEL = TEST_MODEL_ID + ":free";

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final EmbeddingProviderState state = mock(EmbeddingProviderState.class);
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final Queue<String> bodies = new ConcurrentLinkedQueue<>();
    private final Queue<String> authHeaders = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private OpenRouterEmbeddingClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/embeddings", exchange -> {
            authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Reply reply = replies.remove();
            if (reply.retryAfter() != null) {
                exchange.getResponseHeaders().set("Retry-After", reply.retryAfter());
            }
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.setExecutor(task -> Thread.startVirtualThread(task));
        server.start();
        when(state.find(anyString())).thenReturn(new EmbeddingProviderState.State(null, false));
        client = client(REQUEST_MODEL);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void usesConfiguredModelAndReturnsNormalizedVectorsInInputOrder() {
        replies.add(new Reply(200, response(REQUEST_MODEL,
                item(1, 0, 2) + "," + item(0, 3, 4)), null));
        var result = client.embed(List.of("passage: первая сводка", "passage: вторая сводка"));
        assertEquals(1024, result.getFirst().length);
        assertEquals(0.6f, result.getFirst()[0], 0.0001f);
        assertEquals(0.8f, result.getFirst()[1], 0.0001f);
        assertEquals(1f, result.get(1)[1]);
        var request = jsonMapper.readTree(bodies.remove());
        assertEquals(REQUEST_MODEL, request.path("model").asString());
        assertEquals("float", request.path("encoding_format").asString());
        assertEquals("passage: первая сводка", request.path("input").get(0).asString());
    }

    @Test
    void acceptsPaidNemotronModelAndBf16ResponseModelName() {
        var paidClient = client(TEST_MODEL_ID);
        replies.add(new Reply(200, response("nvidia/Nemotron-3.5-Embed-1B-BF16", item(0, 3, 4)), null));
        var result = paidClient.embed(List.of("query: тест"));
        assertEquals(1024, result.getFirst().length);
        assertEquals(0.6f, result.getFirst()[0], 0.0001f);
        assertEquals(0.8f, result.getFirst()[1], 0.0001f);
        var request = jsonMapper.readTree(bodies.remove());
        assertEquals(TEST_MODEL_ID, request.path("model").asString());
    }

    @Test
    void retriesTemporaryFailureOnce() {
        replies.add(new Reply(503, "{}", null));
        replies.add(new Reply(200, response(TEST_MODEL_ID, item(0, 1, 0)), null));
        assertEquals(1f, client.embed(List.of("query: вопрос")).getFirst()[0]);
        assertEquals(2, bodies.size());
    }

    @Test
    void retriesWhenResponseHeadersArriveButBodyStalls() {
        var attempts = new AtomicInteger();
        var finished = new CountDownLatch(1);
        server.createContext("/slow/embeddings", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                byte[] body = response(REQUEST_MODEL, item(0, 1, 0)).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                var output = exchange.getResponseBody();
                if (attempts.incrementAndGet() == 1) {
                    output.write(body, 0, 1);
                    output.flush();
                    try {
                        finished.await(15, TimeUnit.SECONDS);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                    output.write(body, 1, body.length - 1);
                    return;
                }
                output.write(body);
            }
        });
        var slowClient = new OpenRouterEmbeddingClient(jsonMapper, state,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/slow", "test-key", REQUEST_MODEL);
        try {
            assertEquals(1f, slowClient.embed(List.of("query: вопрос")).getFirst()[0]);
            assertEquals(2, attempts.get());
        } finally {
            finished.countDown();
        }
    }

    @Test
    void rejectsResponseForAnotherModel() {
        replies.add(new Reply(200, response("example/other-embedding", item(0, 1, 0)), null));
        var error = assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: вопрос")));
        assertEquals(Code.INVALID_EMBEDDING, error.getCode());
    }

    @Test
    void rateLimitPersistsPauseWithoutImmediateRetry() {
        Instant before = Instant.now();
        replies.add(new Reply(429, "{}", "3600"));
        var error = assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: вопрос")));
        assertTrue(error.isRetryable());
        assertTrue(error.isConfigurationFailure());
        verify(state).pause(anyString(), argThat(until -> !until.isBefore(before.plusSeconds(3600))));
        assertEquals(1, bodies.size());
    }

    @Test
    void acceptsAnHttpDateInRetryAfter() {
        Instant retryAt = Instant.now().plusSeconds(120).truncatedTo(ChronoUnit.SECONDS);
        replies.add(new Reply(503, "{}", DateTimeFormatter.RFC_1123_DATE_TIME.format(retryAt.atZone(ZoneOffset.UTC))));
        assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: вопрос")));
        verify(state).pause(anyString(), eq(retryAt));
        assertEquals(1, bodies.size());
    }

    @Test
    void defaultRateLimitPauseAndInFlightBudgetAreTemporary() {
        Instant before = Instant.now();
        replies.add(new Reply(402, "{\"error\":{\"metadata\":{\"limit_source\":\"openrouter_in_flight_budget\"}}}", null));
        var error = assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: вопрос")));
        assertTrue(error.isRetryable());
        verify(state).pause(anyString(), argThat(until -> !until.isBefore(before.plusSeconds(60))));
    }

    @Test
    void pausesRecognizedBudgetErrorUntilResetTime() {
        Instant reset = Instant.now().plusSeconds(300);
        String response = "{\"error\":{\"metadata\":{\"limit_source\":\"openrouter_key_limit\",\"resets_at\":\""
                + reset + "\"}}}";
        replies.add(new Reply(403, response, null));
        var error = assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: вопрос")));
        assertTrue(error.isRetryable());
        verify(state).pause(anyString(), eq(reset));
    }

    @Test
    void sendsAtMostTwoRequestsOnRepeatedServerError() {
        replies.add(new Reply(503, "{}", null));
        replies.add(new Reply(503, "{}", null));
        var error = assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: вопрос")));
        assertTrue(error.isRetryable());
        assertFalse(error.isConfigurationFailure());
        assertEquals(2, bodies.size());
    }

    @Test
    void rejectsConfiguredPaidModelBeforeCallingProvider() {
        var error = assertThrows(EmbeddingOperationException.class,
                () -> client("other-model").embed(List.of("query: вопрос")));
        assertFalse(error.isRetryable());
        assertTrue(bodies.isEmpty());
    }

    @Test
    void rejectsMissingEndpointBlankModelAndEmptyBatchBeforeNetworkAccess() {
        var unconfigured = new OpenRouterEmbeddingClient(jsonMapper, state,
                "invalid", "test-key", REQUEST_MODEL);
        assertFalse(unconfigured.isAvailable());
        assertFalse(client(" ").isAvailable());
        assertFalse(client("other-model:free").isAvailable());
        assertThrows(IllegalArgumentException.class, () -> client.embed(List.of()));
        verifyNoInteractions(state);
    }

    @Test
    void blocksUnauthorizedKeyButLeavesOtherRequestsPossibleAfterContentError() {
        replies.add(new Reply(403, "{\"error\":{}}", null));
        replies.add(new Reply(401, "{}", null));
        assertFalse(assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("passage: отказ")))
                .isConfigurationFailure());
        verify(state, never()).blockKey(anyString());

        assertTrue(assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("passage: другой текст")))
                .isConfigurationFailure());
        verify(state).blockKey(anyString());
    }

    @ParameterizedTest
    @ValueSource(ints = {402, 404})
    void providerConfigurationFailurePausesAllIndexing(int status) {
        replies.add(new Reply(status, "{}", null));
        var error = assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("passage: текст")));
        assertTrue(error.isConfigurationFailure());
        assertFalse(error.isRetryable());
        verify(state).pause(anyString(), any());
        assertEquals(1, bodies.size());
    }

    @Test
    void keepsHttpReasonWhenPersistingTheBlockFails() {
        var storage = new DataAccessResourceFailureException("test");
        doThrow(storage).when(state).blockKey(anyString());
        replies.add(new Reply(401, "{}", null));
        var error = assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: текст")));
        assertEquals("HTTP_401", error.getReason());
        assertArrayEquals(new Throwable[]{storage}, error.getSuppressed());
    }

    @Test
    void refusesToSendWhilePausedOrBlocked() {
        when(state.find(anyString()))
                .thenReturn(new EmbeddingProviderState.State(Instant.now().plusSeconds(60), false))
                .thenReturn(new EmbeddingProviderState.State(null, true));
        assertTrue(assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: вопрос")))
                .isRetryable());
        assertFalse(assertThrows(EmbeddingOperationException.class, () -> client.embed(List.of("query: вопрос")))
                .isRetryable());
        assertTrue(bodies.isEmpty());
    }

    @Test
    void rejectsInvalidDimensionsDuplicatePositionsZeroNormAndMalformedBody() {
        List<Reply> invalid = List.of(
                new Reply(200, response(REQUEST_MODEL, "{\"index\":0,\"embedding\":[1]}"), null),
                new Reply(200, response(REQUEST_MODEL, item(0, 0, 0)), null),
                new Reply(200, response(REQUEST_MODEL, item(0, 1, 1) + "," + item(0, 1, 1)), null),
                new Reply(200, "{bad json", null),
                new Reply(200, "", null)
        );
        for (int position = 0; position < invalid.size(); position++) {
            replies.add(invalid.get(position));
            var input = position == 2 ? List.of("passage: один", "passage: два") : List.of("query: вопрос");
            assertEquals(Code.INVALID_EMBEDDING, assertThrows(EmbeddingOperationException.class,
                    () -> client.embed(input)).getCode());
        }
        assertEquals(invalid.size(), bodies.size());
    }

    @Test
    void bindsDedicatedEmbeddingPropertiesWithoutFallingBackToOpenAiProperties() {
        String embeddingUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
        var runner = new ApplicationContextRunner()
                .withBean(JsonMapper.class, () -> jsonMapper)
                .withBean(EmbeddingProviderState.class, () -> state)
                .withBean(OpenRouterEmbeddingClient.class);

        replies.add(new Reply(200, response(REQUEST_MODEL, item(0, 1, 0)), null));
        runner.withPropertyValues(
                "spring.ai.openai.base-url=http://127.0.0.1:1/unused",
                "spring.ai.openai.api-key=chat-key",
                "digest.embedding.base-url=" + embeddingUrl,
                "digest.embedding.api-key=embedding-key",
                "digest.embedding.model=" + REQUEST_MODEL
        ).run(context -> {
            var bean = context.getBean(OpenRouterEmbeddingClient.class);
            assertEquals(1f, bean.embed(List.of("query: тест")).getFirst()[0]);
            assertEquals("Bearer embedding-key", authHeaders.remove());
        });

        runner.withPropertyValues(
                "spring.ai.openai.base-url=" + embeddingUrl,
                "spring.ai.openai.api-key=chat-key",
                "digest.embedding.base-url=" + embeddingUrl,
                "digest.embedding.api-key=demo_key",
                "digest.embedding.model=" + REQUEST_MODEL
        ).run(context -> {
            var bean = context.getBean(OpenRouterEmbeddingClient.class);
            assertFalse(bean.isAvailable());
            assertTrue(authHeaders.isEmpty());
        });
    }

    private OpenRouterEmbeddingClient client(String model) {
        return new OpenRouterEmbeddingClient(jsonMapper, state,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/", "test-key", model);
    }

    private String item(int index, int first, int second) {
        String zeros = IntStream.range(2, 2048).mapToObj(ignored -> "0").collect(Collectors.joining(","));
        return "{\"index\":" + index + ",\"embedding\":[" + first + "," + second + "," + zeros + "]}";
    }

    private String response(String model, String items) {
        return "{\"model\":\"" + model + "\",\"data\":[" + items + "],\"usage\":{\"prompt_tokens\":10}}";
    }

    private record Reply(int status, String body, String retryAfter) {}
}
